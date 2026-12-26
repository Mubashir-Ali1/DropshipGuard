package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.aliexpress.AliExpressOAuthService;
import org.example.Service.aliexpress.AliExpressRefParser;
import org.example.Service.aliexpress.AliExpressTokenService;
import org.example.Service.aliexpress.AliExpressTokenService.State;
import org.example.Service.aliexpress.ShipToCountry;
import org.example.Service.aliexpress.SupplierProductService;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.config.AliExpressProperties;
import org.example.entity.ServiceToken;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * AliExpress connection: admin endpoints (behind ADMIN_API_KEY, see AdminKeyInterceptor), the public OAuth
 * callback (protected by the one-time state ticket) and a public, secret-free status.
 */
@RestController
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access(Rule.OWNER)
public class AliExpressController {

    private final AliExpressTokenService tokenService;
    private final AliExpressOAuthService oauthService;
    private final SupplierProductService productService;
    private final AliExpressProperties props;

    public record AdminStatus(String state, String message, boolean configured, boolean connected, String account,
                              LocalDateTime connectedAt, LocalDateTime accessExpiresAt, LocalDateTime refreshExpiresAt,
                              Long daysUntilReconnect, LocalDateTime lastRefreshAt, String lastRefreshError, int refreshFailures,
                              String businessApiUrl, String authApiUrl, String redirectUri, String appKeyHint,
                              String defaultCountry, int maxCallsPerSecond, long cachedProducts) {
    }

    public record PublicStatus(String state, boolean ready, String message) {
    }

    public record CodeRequest(String code) {
    }

    // ================================================================ admin

    @Operation(summary = "AliExpress connection status (admin)")
    @GetMapping(value = URIs.BASE + "/admin/aliexpress/status", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView adminStatus() {
        return new CommonView(200, "Status fetched", buildStatus());
    }

    @Operation(summary = "Start connecting an AliExpress account (admin)",
            description = "Returns the AliExpress consent link with a one-time security ticket (valid 10 minutes).")
    @PostMapping(value = URIs.BASE + "/admin/aliexpress/connect", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView connect() {
        AliExpressOAuthService.ConnectLink link = oauthService.start();
        return new CommonView(200, "Open the link, sign in to AliExpress and approve. You'll come back here automatically.", link);
    }

    @Operation(summary = "Connect with a pasted authorization code (admin)",
            description = "For when AliExpress can't redirect to this server (e.g. local testing). The code lasts 30 minutes.")
    @PostMapping(value = URIs.BASE + "/admin/aliexpress/token", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView connectWithCode(@RequestBody(required = false) CodeRequest req) {
        ServiceToken t = oauthService.completeManually(req == null ? null : req.code());
        return new CommonView(200, connectedMessage(t), buildStatus());
    }

    @Operation(summary = "Renew the access token now (admin)")
    @PostMapping(value = URIs.BASE + "/admin/aliexpress/refresh", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView refresh() {
        try {
            tokenService.refreshNow();
        } catch (org.example.Service.aliexpress.AliExpressException e) {
            throw new BusinessException(e.needsAdmin() ? 400 : 503, e.getMessage());
        }
        return new CommonView(200, "Access token renewed", buildStatus());
    }

    @Operation(summary = "Disconnect the AliExpress account (admin)")
    @DeleteMapping(value = URIs.BASE + "/admin/aliexpress/connection", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView disconnect() {
        if (tokenService.token().isEmpty()) {
            throw BusinessException.notFound("No AliExpress account is connected.");
        }
        tokenService.disconnect();
        return new CommonView(200, "AliExpress disconnected. Supplier lookups stop until you connect again.", buildStatus());
    }

    @Operation(summary = "Test a product lookup (admin)", description = "Always asks AliExpress (within the 2-minute re-check limit).")
    @GetMapping(value = URIs.BASE + "/admin/aliexpress/test", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView test(@RequestParam(required = false) String ref, @RequestParam(required = false) String country) {
        String id = AliExpressRefParser.productId(ref);
        String c = ShipToCountry.normalize(country, props.defaultCountryCode());
        return new CommonView(200, "Lookup worked", productService.lookup(id, c, props.defaultCurrencyCode(), true));
    }

    // ================================================================ public

    @Operation(summary = "Is AliExpress ready? (public, no secrets)")
    @Access(Rule.PUBLIC)
    @GetMapping(value = URIs.BASE + "/aliexpress/status", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView publicStatus() {
        State s = tokenService.state();
        boolean ready = s == State.CONNECTED || s == State.RECONNECT_SOON || s == State.REFRESH_FAILING;
        String msg = switch (s) {
            case NOT_CONFIGURED, NOT_CONNECTED -> "AliExpress isn't connected yet. Ask the admin to connect it.";
            case EXPIRED -> "The AliExpress connection has expired. Ask the admin to reconnect it.";
            case REFRESH_FAILING -> "AliExpress is connected, but renewing the connection is failing. Lookups may stop soon.";
            default -> "AliExpress is connected.";
        };
        return new CommonView(200, msg, new PublicStatus(s.name(), ready, msg));
    }

    @Operation(summary = "OAuth callback (AliExpress redirects here)")
    @Access(Rule.PUBLIC)
    @GetMapping(value = {URIs.BASE + "/aliexpress/oauth/callback", "/gen-token"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> callback(@RequestParam(required = false) String code,
                                           @RequestParam(required = false) String state,
                                           @RequestParam(required = false) String error) {
        try {
            ServiceToken t = oauthService.complete(code, state, error);
            return ResponseEntity.ok(page(true, "AliExpress connected", connectedMessage(t)));
        } catch (BusinessException e) {
            return ResponseEntity.ok(page(false, "Couldn't connect AliExpress", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.ok(page(false, "Couldn't connect AliExpress", "Something went wrong on the server. Please try again."));
        }
    }

    // ================================================================ helpers

    private AdminStatus buildStatus() {
        State s = tokenService.state();
        ServiceToken t = tokenService.token().orElse(null);
        Long days = null;
        if (t != null && t.getRefreshExpiresAt() != null) {
            days = Math.max(0, Duration.between(LocalDateTime.now(ZoneOffset.UTC), t.getRefreshExpiresAt()).toDays());
        }
        String key = props.getApp().getKey();
        String hint = key == null || key.isBlank() ? null : "***" + key.trim().substring(Math.max(0, key.trim().length() - 3));
        return new AdminStatus(s.name(), AliExpressTokenService.describe(s, t), props.isConfigured(),
                t != null && s != State.EXPIRED, t == null ? null : t.getAccount(),
                t == null ? null : t.getConnectedAt(), t == null ? null : t.getExpiresAt(), t == null ? null : t.getRefreshExpiresAt(),
                days, t == null ? null : t.getLastRefreshAt(), t == null ? null : t.getLastRefreshError(),
                t == null ? 0 : t.getRefreshFailures(), props.businessBaseUrl(), props.authBaseUrl(), props.redirectUri(), hint,
                props.defaultCountryCode(), props.getMaxCallsPerSecond(), productService.cachedCount());
    }

    private static String connectedMessage(ServiceToken t) {
        String who = t.getAccount() != null ? " as " + t.getAccount() : "";
        String until = t.getRefreshExpiresAt() != null
                ? " Reconnect before " + t.getRefreshExpiresAt().toLocalDate() + " (AliExpress connections last about 60 days)." : "";
        return "AliExpress is connected" + who + "." + until;
    }

    /** Small self-contained page for the browser that AliExpress redirected. Every text is HTML-escaped. */
    static String page(boolean ok, String title, String message) {
        String color = ok ? "#059669" : "#dc2626";
        String icon = ok ? "&#10004;" : "&#10006;";
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + HtmlUtils.htmlEscape(title) + "</title><style>"
                + "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#f8fafc;"
                + "font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#0f172a;padding:16px;box-sizing:border-box}"
                + ".card{max-width:440px;width:100%;background:#fff;border:1px solid #e2e8f0;border-radius:16px;padding:28px;text-align:center;"
                + "box-shadow:0 10px 30px rgba(15,23,42,.08)}.icon{width:56px;height:56px;border-radius:50%;display:inline-flex;align-items:center;"
                + "justify-content:center;font-size:26px;color:#fff;background:" + color + "}h1{font-size:20px;margin:16px 0 8px}"
                + "p{margin:0 0 20px;color:#475569;line-height:1.5}a{display:inline-block;padding:10px 18px;border-radius:10px;background:#4f46e5;"
                + "color:#fff;text-decoration:none;font-weight:600}</style></head><body><div class=\"card\"><div class=\"icon\">" + icon + "</div>"
                + "<h1>" + HtmlUtils.htmlEscape(title) + "</h1><p>" + HtmlUtils.htmlEscape(message) + "</p>"
                + "<a href=\"/admin/aliexpress\">Back to the AliExpress page</a></div></body></html>";
    }
}

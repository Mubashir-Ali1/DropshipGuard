package org.example.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * AliExpress Open Platform settings. Secrets (app key / secret) only ever come from the environment
 * (.env on the server); nothing secret is stored in the code or the Docker image.
 *
 * Base URLs are host-only: the official SDK adds "/sync" (business calls) and "/rest" (token calls)
 * itself, so a URL typed with either suffix is normalised back to the host.
 */
@Data
@Component
@ConfigurationProperties(prefix = "aliexpress")
public class AliExpressProperties {

    public static final String DEFAULT_BASE_URL = "https://api-sg.aliexpress.com";
    public static final String DEFAULT_AUTHORIZE_URL = "https://api-sg.aliexpress.com/oauth/authorize";

    private Api api = new Api();
    private Auth auth = new Auth();
    private App app = new App();
    private OAuth oauth = new OAuth();

    /** Ship-to country used when a lookup doesn't say (prices, stock and delivery depend on it). */
    private String defaultCountry = "US";
    private String currency = "USD";
    private String language = "EN";

    private int connectTimeoutMs = 5_000;
    private int readTimeoutMs = 15_000;
    /** Attempts per call; AliExpress throttles ~1-2% of calls even under the limit, so retries are normal. */
    private int maxAttempts = 3;
    /** Steady pace towards AliExpress (their limit is far higher); protects the shared app quota. */
    private int maxCallsPerSecond = 5;
    /** A product looked up again within this time is served from the database. */
    private int cacheTtlHours = 6;
    /** "Re-sync now" never calls AliExpress again if the last reading is younger than this. */
    private int minRefreshSeconds = 120;
    /** Product lookups allowed per IP address per minute (no login system yet). */
    private int lookupsPerMinutePerIp = 30;

    @Data
    public static class Api {
        /** Business API host (product calls), e.g. https://api-sg.aliexpress.com or https://api-pre.aliexpress.com. */
        private String url;
    }

    @Data
    public static class Auth {
        /** Token API host (create / refresh). Defaults to the standard gateway. */
        private String url;
    }

    @Data
    public static class App {
        private String key;
        private String secret;
    }

    @Data
    public static class OAuth {
        /** Callback registered in the AliExpress app console, e.g. https://your-domain/ecom/api/v1/aliexpress/oauth/callback */
        private String redirectUri;
        private String authorizeUrl = DEFAULT_AUTHORIZE_URL;
        /** How long a "Connect AliExpress" link stays valid. */
        private int stateTtlMinutes = 10;
    }

    public boolean isConfigured() {
        return notBlank(app.getKey()) && notBlank(app.getSecret());
    }

    public String businessBaseUrl() {
        return normalizeBaseUrl(api.getUrl());
    }

    public String authBaseUrl() {
        return normalizeBaseUrl(auth.getUrl());
    }

    public String authorizeUrl() {
        String u = oauth.getAuthorizeUrl();
        return notBlank(u) ? u.trim() : DEFAULT_AUTHORIZE_URL;
    }

    public String redirectUri() {
        return notBlank(oauth.getRedirectUri()) ? oauth.getRedirectUri().trim() : null;
    }

    /** Currency used when the lookup and the client don't give a supported one. */
    public String defaultCurrencyCode() {
        return notBlank(currency) && currency.trim().length() == 3 ? currency.trim().toUpperCase(Locale.ROOT) : "USD";
    }

    public String defaultCountryCode() {
        return notBlank(defaultCountry) ? defaultCountry.trim().toUpperCase(Locale.ROOT) : "US";
    }

    /** "https://api-pre.aliexpress.com/sync/" -> "https://api-pre.aliexpress.com"; blank -> the standard gateway. */
    public static String normalizeBaseUrl(String url) {
        if (!notBlank(url)) {
            return DEFAULT_BASE_URL;
        }
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.endsWith("/sync") || lower.endsWith("/rest")) {
            u = u.substring(0, u.length() - 5);
        }
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        if (!u.toLowerCase(Locale.ROOT).startsWith("http://") && !u.toLowerCase(Locale.ROOT).startsWith("https://")) {
            u = "https://" + u;
        }
        return u;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}

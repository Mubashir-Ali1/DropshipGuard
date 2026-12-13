package org.example.Service.aliexpress;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.config.AliExpressProperties;
import org.example.entity.OAuthState;
import org.example.entity.ServiceToken;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.regex.Pattern;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * The "Connect AliExpress" flow with a one-time state ticket:
 * admin starts → AliExpress consent page → AliExpress calls our callback with code + state → state checked
 * (known, unused, not expired) and used up in one atomic step → code exchanged for tokens.
 */
@Service
@RequiredArgsConstructor
public class AliExpressOAuthService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9_\\-.]{4,200}$");
    private static final Pattern STATE = Pattern.compile("^[a-f0-9]{64}$");

    private final AliExpressProperties props;
    private final AliExpressTokenService tokenService;
    private final MongoTemplate mongo;

    public record ConnectLink(String authorizeUrl, Date expiresAt, String redirectUri) {
    }

    /** Starts a connection: a fresh state ticket and the AliExpress consent link that carries it. */
    public ConnectLink start() {
        if (!props.isConfigured()) {
            throw new BusinessException(400, AliExpressErrors.friendly(AliExpressException.Kind.NOT_CONFIGURED));
        }
        String redirect = props.redirectUri();
        if (redirect == null) {
            throw new BusinessException(400, "Set ALIEXPRESS_REDIRECT_URI in the .env file to the callback address registered in your "
                    + "AliExpress app, e.g. https://your-domain/ecom/api/v1/aliexpress/oauth/callback, then restart.");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        OAuthState s = new OAuthState();
        s.setState(HexFormat.of().formatHex(bytes));
        Instant now = Instant.now();
        s.setCreatedAt(Date.from(now));
        s.setExpiresAt(Date.from(now.plusSeconds(60L * Math.max(1, props.getOauth().getStateTtlMinutes()))));
        mongo.insert(s);
        String base = props.authorizeUrl();
        String url = base + (base.contains("?") ? "&" : "?")
                + "response_type=code"
                + "&force_auth=true"
                + "&redirect_uri=" + enc(redirect)
                + "&client_id=" + enc(props.getApp().getKey().trim())
                + "&state=" + s.getState();
        return new ConnectLink(url, s.getExpiresAt(), redirect);
    }

    /** Callback from AliExpress. Throws a {@link BusinessException} with a friendly reason when anything is wrong. */
    public ServiceToken complete(String code, String state, String error) {
        if (error != null && !error.isBlank()) {
            throw new BusinessException(400, "The AliExpress connection was cancelled or refused. Start again from the admin page if you still want to connect.");
        }
        if (state == null || state.isBlank()) {
            throw new BusinessException(400, "This connection link is incomplete (no security ticket). Start again from the admin page.");
        }
        if (!STATE.matcher(state).matches()) {
            throw new BusinessException(400, "This connection link isn't valid. Start again from the admin page.");
        }
        consume(state);
        return exchange(code);
    }

    /** Admin pastes the code by hand (when the callback address can't reach this server, e.g. local testing). */
    public ServiceToken completeManually(String code) {
        return exchange(code);
    }

    private ServiceToken exchange(String code) {
        if (code == null || code.isBlank()) {
            throw new BusinessException(400, "AliExpress didn't send an authorization code. Start the connection again.");
        }
        String c = code.trim();
        if (!CODE.matcher(c).matches()) {
            throw new BusinessException(400, "That authorization code doesn't look right. Copy it again from the AliExpress page (it lasts 30 minutes).");
        }
        try {
            return tokenService.connectWithCode(c);
        } catch (AliExpressException e) {
            if (e.getKind() == AliExpressException.Kind.TOKEN_INVALID) {
                throw new BusinessException(400, "AliExpress didn't accept the authorization code. It may be wrong, expired "
                        + "(codes last 30 minutes) or already used. Start the connection again.");
            }
            throw new BusinessException(e.needsAdmin() ? 400 : 503, e.getMessage());
        }
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    /** Uses the ticket up in one atomic step, so the same link can never be used twice. */
    private void consume(String state) {
        Date now = new Date();
        OAuthState used = mongo.findAndModify(
                query(where("state").is(state).and("used").is(false).and("expiresAt").gt(now)),
                new Update().set("used", true).set("usedAt", now),
                FindAndModifyOptions.options().returnNew(true),
                OAuthState.class);
        if (used != null) {
            return;
        }
        OAuthState known = mongo.findOne(query(where("state").is(state)), OAuthState.class);
        if (known == null) {
            throw new BusinessException(400, "This connection link has expired or isn't recognised. Start again from the admin page.");
        }
        if (known.isUsed()) {
            throw new BusinessException(409, "This connection link was already used. If the account isn't connected, start again from the admin page.");
        }
        throw new BusinessException(400, "This connection link has expired (links last " + props.getOauth().getStateTtlMinutes()
                + " minutes). Start again from the admin page.");
    }
}

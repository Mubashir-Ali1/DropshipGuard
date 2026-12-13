package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import com.global.iop.api.IopRequest;
import lombok.RequiredArgsConstructor;
import org.example.config.AliExpressProperties;
import org.example.entity.ServiceToken;
import org.example.repository.TokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Keeps the server's AliExpress connection alive.
 *
 * <ul>
 *   <li>Calls get a token that is valid for at least 10 more minutes; otherwise it is renewed first.</li>
 *   <li>A background job renews the access token a day before it expires (hourly attempts, so a failure is
 *       retried long before anything stops working). Failures are recorded for the admin status page.</li>
 *   <li>Only one renewal runs at a time, so two requests can never use the same refresh token twice.</li>
 *   <li>The refresh token itself expires (~60 days with an Online app) and renewing doesn't extend it:
 *       the status shows "reconnect soon" 7 days before.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AliExpressTokenService {

    private static final Logger LOG = LoggerFactory.getLogger(AliExpressTokenService.class);
    static final Duration USE_MARGIN = Duration.ofMinutes(10);
    static final Duration RENEW_WITHIN = Duration.ofDays(1);
    static final Duration RECONNECT_WARNING = Duration.ofDays(7);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");

    public enum State { NOT_CONFIGURED, NOT_CONNECTED, CONNECTED, RECONNECT_SOON, REFRESH_FAILING, EXPIRED }

    private final TokenRepository repo;
    private final AliExpressGateway gateway;
    private final AliExpressProperties props;
    private final ReentrantLock refreshLock = new ReentrantLock();

    // ================================================================ use

    /** A working access token, renewed first if needed. Throws an {@link AliExpressException} explaining why not. */
    public String getValidAccessToken() {
        if (!props.isConfigured()) {
            throw new AliExpressException(AliExpressException.Kind.NOT_CONFIGURED, AliExpressErrors.friendly(AliExpressException.Kind.NOT_CONFIGURED));
        }
        ServiceToken t = current();
        if (usable(t, USE_MARGIN)) {
            return t.getAccessToken();
        }
        return refresh(false).getAccessToken();
    }

    // ================================================================ admin actions

    /** Exchanges an authorization code (valid 30 minutes) for tokens and stores them, replacing any old connection. */
    public ServiceToken connectWithCode(String code) {
        IopRequest request = new IopRequest();
        request.setApiName("/auth/token/create");
        request.addApiParameter("code", code);
        JsonNode body = gateway.callAuth(request);

        List<ServiceToken> existing = repo.findAll();
        ServiceToken t = new ServiceToken();
        if (!existing.isEmpty()) {
            t.setId(existing.get(0).getId());
        }
        AliExpressTokenParser.apply(body, t, Instant.now());
        t.setConnectedAt(nowUtc());
        t.setRefreshFailures(0);
        ServiceToken saved = repo.save(t);
        // Only one connection per server: drop any leftovers from older versions.
        existing.stream().skip(1).forEach(repo::delete);
        LOG.info("AliExpress connected (account {}), access valid until {}, reconnect before {}",
                saved.getAccount(), saved.getExpiresAt(), saved.getRefreshExpiresAt());
        return saved;
    }

    /** Renews the access token now (admin "Renew now"). */
    public ServiceToken refreshNow() {
        return refresh(true);
    }

    public void disconnect() {
        repo.deleteAll();
        LOG.info("AliExpress disconnected by admin");
    }

    // ================================================================ renewal

    private ServiceToken refresh(boolean force) {
        refreshLock.lock();
        try {
            // Read again: another request may have renewed it while we waited for the lock.
            ServiceToken t = current();
            if (!force && usable(t, USE_MARGIN)) {
                return t;
            }
            if (t.getRefreshToken() == null || t.getRefreshToken().isBlank()) {
                throw new AliExpressException(AliExpressException.Kind.TOKEN_INVALID,
                        "The AliExpress connection can't be renewed automatically. The admin needs to reconnect it.");
            }
            if (t.getRefreshExpiresAt() != null && !t.getRefreshExpiresAt().isAfter(nowUtc())) {
                throw new AliExpressException(AliExpressException.Kind.TOKEN_INVALID,
                        "The AliExpress connection expired on " + DAY.format(t.getRefreshExpiresAt()) + ". The admin needs to reconnect it.");
            }
            IopRequest request = new IopRequest();
            request.setApiName("/auth/token/refresh");
            request.addApiParameter("refresh_token", t.getRefreshToken());
            try {
                JsonNode body = gateway.callAuth(request);
                AliExpressTokenParser.apply(body, t, Instant.now());
                t.setLastRefreshAt(nowUtc());
                t.setRefreshFailures(0);
                t.setLastRefreshError(null);
                t.setLastRefreshErrorAt(null);
                return repo.save(t);
            } catch (AliExpressException e) {
                t.setRefreshFailures(t.getRefreshFailures() + 1);
                t.setLastRefreshError(e.getMessage());
                t.setLastRefreshErrorAt(nowUtc());
                repo.save(t);
                throw e;
            }
        } finally {
            refreshLock.unlock();
        }
    }

    /** Renews a day before expiry; runs hourly so a failed attempt is retried well before anything breaks. */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void scheduledRefresh() {
        if (!props.isConfigured()) {
            return;
        }
        repo.findFirstBy().ifPresent(t -> {
            if (t.getRefreshToken() == null || t.getRefreshToken().isBlank() || t.getExpiresAt() == null) {
                return;
            }
            if (t.getExpiresAt().isAfter(nowUtc().plus(RENEW_WITHIN))) {
                return;
            }
            if (t.getRefreshExpiresAt() != null && !t.getRefreshExpiresAt().isAfter(nowUtc())) {
                if (t.getRefreshFailures() == 0) {
                    LOG.warn("AliExpress connection expired; an admin must reconnect");
                }
                return;
            }
            try {
                ServiceToken renewed = refresh(true);
                LOG.info("AliExpress access token renewed; valid until {}", renewed.getExpiresAt());
            } catch (AliExpressException e) {
                LOG.warn("AliExpress token renewal failed (attempt {}): {}", t.getRefreshFailures() + 1, e.getMessage());
            } catch (RuntimeException e) {
                LOG.warn("AliExpress token renewal failed unexpectedly", e);
            }
        });
    }

    // ================================================================ status

    public State state() {
        if (!props.isConfigured()) {
            return State.NOT_CONFIGURED;
        }
        return repo.findFirstBy().map(this::state).orElse(State.NOT_CONNECTED);
    }

    State state(ServiceToken t) {
        LocalDateTime now = nowUtc();
        boolean accessOk = usable(t, Duration.ZERO);
        boolean refreshOk = t.getRefreshToken() != null && !t.getRefreshToken().isBlank()
                && (t.getRefreshExpiresAt() == null || t.getRefreshExpiresAt().isAfter(now));
        if (!accessOk && !refreshOk) {
            return State.EXPIRED;
        }
        if (t.getRefreshFailures() > 0 && (!accessOk || t.getExpiresAt() == null || t.getExpiresAt().isBefore(now.plus(RENEW_WITHIN)))) {
            return State.REFRESH_FAILING;
        }
        if (t.getRefreshExpiresAt() != null && t.getRefreshExpiresAt().isBefore(now.plus(RECONNECT_WARNING))) {
            return State.RECONNECT_SOON;
        }
        return State.CONNECTED;
    }

    public static String describe(State state, ServiceToken t) {
        return switch (state) {
            case NOT_CONFIGURED -> "AliExpress isn't set up on this server. Add ALIEXPRESS_APP_KEY and ALIEXPRESS_APP_SECRET to the .env file and restart.";
            case NOT_CONNECTED -> "No AliExpress account is connected. Click \"Connect AliExpress\" to link one.";
            case CONNECTED -> "Connected and working. The access token renews automatically.";
            case RECONNECT_SOON -> "Connected, but the connection ends on " + DAY.format(t.getRefreshExpiresAt())
                    + ". Reconnect before then to avoid an interruption.";
            case REFRESH_FAILING -> "Couldn't renew the access token" + (t != null && t.getLastRefreshError() != null ? ": " + t.getLastRefreshError() : "")
                    + ". Try \"Renew now\", or reconnect.";
            case EXPIRED -> "The AliExpress connection has expired. Click \"Connect AliExpress\" to reconnect.";
        };
    }

    public java.util.Optional<ServiceToken> token() {
        return repo.findFirstBy();
    }

    // ================================================================ helpers

    private ServiceToken current() {
        return repo.findFirstBy().orElseThrow(() -> new AliExpressException(AliExpressException.Kind.NOT_CONNECTED,
                AliExpressErrors.friendly(AliExpressException.Kind.NOT_CONNECTED)));
    }

    private boolean usable(ServiceToken t, Duration margin) {
        return t.getAccessToken() != null && !t.getAccessToken().isBlank()
                && (t.getExpiresAt() == null || t.getExpiresAt().isAfter(nowUtc().plus(margin)));
    }

    static LocalDateTime nowUtc() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}

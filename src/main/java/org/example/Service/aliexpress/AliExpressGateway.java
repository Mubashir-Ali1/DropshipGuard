package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.global.iop.api.IopClient;
import com.global.iop.api.IopClientImpl;
import com.global.iop.api.IopRequest;
import com.global.iop.api.IopResponse;
import com.global.iop.domain.Protocol;
import com.global.iop.util.ApiException;
import com.global.iop.util.IopLogger;
import org.example.config.AliExpressProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * The only class that talks to AliExpress. Every call goes through here so that pacing, retries, timeouts
 * and error handling are the same everywhere (product lookups now, the scheduled checker later).
 *
 * <ul>
 *   <li>Steady pace: at most {@code maxCallsPerSecond} calls, far below AliExpress's 500/s.</li>
 *   <li>Throttling ("frequency exceeds the limit") is normal for ~1-2% of calls: wait 1-2 s and retry.</li>
 *   <li>Network errors and timeouts: retry with a growing wait.</li>
 *   <li>Everything else becomes an {@link AliExpressException} with a kind and a friendly message.</li>
 * </ul>
 * Tokens and secrets are never logged; the SDK's own request logger is switched off for that reason.
 */
@Component
public class AliExpressGateway {

    private static final Logger LOG = LoggerFactory.getLogger(AliExpressGateway.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AliExpressProperties props;
    private final Object paceLock = new Object();
    private long nextSlotNanos;

    private volatile IopClient businessClient;
    private volatile IopClient authClient;

    public AliExpressGateway(AliExpressProperties props) {
        this.props = props;
        IopLogger.setNeedEnableLogger(false);
    }

    /** Business API call (e.g. aliexpress.ds.product.get), signed with the connected account's access token. */
    public JsonNode callBusiness(IopRequest request, String accessToken) {
        requireConfigured();
        return run(request.getApiName(), () -> business().execute(request, accessToken, Protocol.TOP));
    }

    /** Token API call (/auth/token/create, /auth/token/refresh), with the same pacing and retries. */
    public JsonNode callAuth(IopRequest request) {
        requireConfigured();
        return run(request.getApiName(), () -> auth().execute(request, Protocol.GOP));
    }

    private interface Call {
        IopResponse execute() throws ApiException;
    }

    private JsonNode run(String apiName, Call call) {
        int attempts = Math.max(1, props.getMaxAttempts());
        AliExpressException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            pace();
            try {
                IopResponse response = call.execute();
                JsonNode body = parse(response == null ? null : response.getGopResponseBody());
                String code = firstNonBlank(response == null ? null : response.getGopErrorCode(), AliExpressErrors.code(body));
                String message = firstNonBlank(response == null ? null : response.getGopErrorMessage(), AliExpressErrors.message(body));
                AliExpressException.Kind kind = AliExpressErrors.classify(code, message);
                if (kind == null) {
                    return body;
                }
                last = new AliExpressException(kind, AliExpressErrors.friendly(kind), code, null);
                if (kind == AliExpressException.Kind.RATE_LIMITED && attempt < attempts) {
                    LOG.debug("AliExpress {} throttled (attempt {}), retrying", apiName, attempt);
                    sleep(1_000 + ThreadLocalRandom.current().nextInt(1_000));
                    continue;
                }
                LOG.warn("AliExpress {} failed: kind={} code={} message={}", apiName, kind, code, message);
                throw last;
            } catch (ApiException e) {
                last = new AliExpressException(AliExpressException.Kind.NETWORK,
                        AliExpressErrors.friendly(AliExpressException.Kind.NETWORK), null, e);
                if (attempt < attempts) {
                    LOG.debug("AliExpress {} network error (attempt {}): {}", apiName, attempt, e.getMessage());
                    sleep(500L * attempt * attempt);
                    continue;
                }
                LOG.warn("AliExpress {} unreachable after {} attempts: {}", apiName, attempts, e.getMessage());
                throw last;
            } catch (AliExpressException e) {
                throw e;
            } catch (RuntimeException e) {
                LOG.warn("AliExpress {} unexpected error", apiName, e);
                throw new AliExpressException(AliExpressException.Kind.API_ERROR,
                        AliExpressErrors.friendly(AliExpressException.Kind.API_ERROR), null, e);
            }
        }
        throw last != null ? last : new AliExpressException(AliExpressException.Kind.API_ERROR,
                AliExpressErrors.friendly(AliExpressException.Kind.API_ERROR));
    }

    private static JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            throw new AliExpressException(AliExpressException.Kind.API_ERROR, "AliExpress sent an empty answer. Please try again.");
        }
        try {
            return MAPPER.readTree(body);
        } catch (Exception e) {
            throw new AliExpressException(AliExpressException.Kind.API_ERROR, "AliExpress sent an answer that couldn't be read.", null, e);
        }
    }

    /** Keeps calls evenly spaced so a burst of lookups can never hammer AliExpress. */
    private void pace() {
        int perSecond = Math.max(1, props.getMaxCallsPerSecond());
        long interval = 1_000_000_000L / perSecond;
        long waitNanos;
        synchronized (paceLock) {
            long now = System.nanoTime();
            long slot = Math.max(now, nextSlotNanos);
            nextSlotNanos = slot + interval;
            waitNanos = slot - now;
        }
        if (waitNanos > 0) {
            sleep(waitNanos / 1_000_000L, (int) (waitNanos % 1_000_000L));
        }
    }

    private static void sleep(long millis) {
        sleep(millis, 0);
    }

    private static void sleep(long millis, int nanos) {
        try {
            Thread.sleep(millis, nanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AliExpressException(AliExpressException.Kind.NETWORK, "The AliExpress request was interrupted.");
        }
    }

    private void requireConfigured() {
        if (!props.isConfigured()) {
            throw new AliExpressException(AliExpressException.Kind.NOT_CONFIGURED,
                    AliExpressErrors.friendly(AliExpressException.Kind.NOT_CONFIGURED));
        }
    }

    private IopClient business() {
        IopClient c = businessClient;
        if (c == null) {
            synchronized (this) {
                if (businessClient == null) {
                    businessClient = newClient(props.businessBaseUrl());
                }
                c = businessClient;
            }
        }
        return c;
    }

    private IopClient auth() {
        IopClient c = authClient;
        if (c == null) {
            synchronized (this) {
                if (authClient == null) {
                    authClient = newClient(props.authBaseUrl());
                }
                c = authClient;
            }
        }
        return c;
    }

    private IopClient newClient(String baseUrl) {
        IopClientImpl client = new IopClientImpl(baseUrl, props.getApp().getKey().trim(), props.getApp().getSecret().trim(),
                props.getConnectTimeoutMs(), props.getReadTimeoutMs());
        client.setNeedEnableLogger(false);
        return client;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}

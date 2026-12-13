package org.example.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.example.common.BusinessException;
import org.example.common.SlidingWindowLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Guards every {@code /ecom/api/v1/admin/**} endpoint with the server's ADMIN_API_KEY (header X-Admin-Key)
 * until a real login system exists.
 *
 * <ul>
 *   <li>Fails closed: no key (or a key shorter than 16 characters) on the server means admin is switched off.</li>
 *   <li>Constant-time comparison, so the key can't be guessed from response timing.</li>
 *   <li>10 wrong keys from one address within 15 minutes blocks that address for the rest of the window.</li>
 * </ul>
 */
@Component
public class AdminKeyInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Admin-Key";
    static final int MIN_KEY_LENGTH = 16;
    private static final Logger LOG = LoggerFactory.getLogger(AdminKeyInterceptor.class);

    private final String adminKey;
    private final SlidingWindowLimiter failures = new SlidingWindowLimiter(10, 15 * 60_000L);

    public AdminKeyInterceptor(@Value("${app.admin.api-key:}") String adminKey) {
        this.adminKey = adminKey == null ? "" : adminKey.trim();
        if (this.adminKey.isEmpty()) {
            LOG.warn("ADMIN_API_KEY is not set: admin endpoints (AliExpress connection) are switched off");
        } else if (this.adminKey.length() < MIN_KEY_LENGTH) {
            LOG.warn("ADMIN_API_KEY is shorter than {} characters: admin endpoints are switched off until it is longer", MIN_KEY_LENGTH);
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // CORS pre-flight carries no key
        }
        if (adminKey.length() < MIN_KEY_LENGTH) {
            throw new BusinessException(503, "Admin access is switched off on this server. Set ADMIN_API_KEY (at least "
                    + MIN_KEY_LENGTH + " characters) in the .env file and restart.");
        }
        String ip = clientIp(request);
        if (failures.isBlocked(ip)) {
            throw new BusinessException(429, "Too many wrong admin keys. Wait 15 minutes and try again.");
        }
        String given = request.getHeader(HEADER);
        if (given == null || given.isBlank()) {
            throw new BusinessException(401, "Enter the admin key to use this page.");
        }
        if (!MessageDigest.isEqual(given.trim().getBytes(StandardCharsets.UTF_8), adminKey.getBytes(StandardCharsets.UTF_8))) {
            failures.record(ip);
            LOG.warn("Wrong admin key from {}", ip);
            throw new BusinessException(401, "That admin key isn't right.");
        }
        failures.reset(ip);
        return true;
    }

    /** Behind nginx the real address is in X-Real-IP (the backend container isn't reachable directly). */
    public static String clientIp(HttpServletRequest request) {
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) {
            return real.trim();
        }
        String fwd = request.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            return fwd.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}

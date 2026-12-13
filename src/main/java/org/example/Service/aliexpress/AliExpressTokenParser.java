package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import org.example.entity.ServiceToken;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Reads a token answer (/auth/token/create or /auth/token/refresh) into a {@link ServiceToken}.
 * AliExpress has sent expiry both as absolute epoch milliseconds ("expire_time", "refresh_token_valid_time")
 * and as seconds from now ("expires_in", "refresh_expires_in"), so both are understood. An answer without an
 * access token is an error and is never saved (saving it would break every later call).
 */
public final class AliExpressTokenParser {

    private AliExpressTokenParser() {
    }

    public static ServiceToken apply(JsonNode body, ServiceToken target, Instant now) {
        String access = text(body, "access_token");
        if (access == null) {
            String msg = AliExpressErrors.message(body);
            throw new AliExpressException(AliExpressException.Kind.TOKEN_INVALID,
                    "AliExpress didn't give an access token" + (msg != null ? ": " + msg : ".")
                            + " The authorization code may be wrong, expired (it lasts 30 minutes) or already used. Connect again.",
                    AliExpressErrors.code(body), null);
        }
        target.setAccessToken(access);
        String refresh = text(body, "refresh_token");
        if (refresh != null) {
            target.setRefreshToken(refresh);
        }
        LocalDateTime accessExp = expiry(body, "expire_time", "expires_in", now);
        if (accessExp != null) {
            target.setExpiresAt(accessExp);
        }
        LocalDateTime refreshExp = expiry(body, "refresh_token_valid_time", "refresh_expires_in", now);
        if (refreshExp != null) {
            target.setRefreshExpiresAt(refreshExp);
        }
        String account = firstText(body, "account", "user_nick", "seller_nick");
        if (account != null) {
            target.setAccount(account);
        }
        String userId = firstText(body, "user_id", "seller_id", "havana_id");
        if (userId != null) {
            target.setAeUserId(userId);
        }
        return target;
    }

    /** Absolute epoch-ms field first, then a seconds-from-now field. Zero or negative means "not given". */
    static LocalDateTime expiry(JsonNode body, String epochMsField, String secondsField, Instant now) {
        long epochMs = body.path(epochMsField).asLong(0);
        if (epochMs > 0) {
            // Some answers give seconds instead of milliseconds; anything before 2001 in ms is really seconds.
            if (epochMs < 1_000_000_000_000L) {
                epochMs *= 1000;
            }
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneOffset.UTC);
        }
        long seconds = body.path(secondsField).asLong(0);
        if (seconds > 0) {
            return LocalDateTime.ofInstant(now.plusSeconds(seconds), ZoneOffset.UTC);
        }
        return null;
    }

    private static String text(JsonNode body, String field) {
        String v = body.path(field).asText("");
        return v.isBlank() ? null : v.trim();
    }

    private static String firstText(JsonNode body, String... fields) {
        for (String f : fields) {
            String v = text(body, f);
            if (v != null) {
                return v;
            }
        }
        return null;
    }
}

package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;
import java.util.Set;

/**
 * Sorts AliExpress error codes into {@link AliExpressException.Kind}s and gives each kind a message a user can
 * act on. Pure functions, unit-tested.
 */
public final class AliExpressErrors {

    private static final Set<String> RATE_LIMIT_CODES = Set.of(
            "apicalllimit", "appcalllimit", "apiaccesslimit", "accessfrequencylimit", "frequencylimit", "isp.call-limited");
    private static final Set<String> TOKEN_CODES = Set.of(
            "illegalaccesstoken", "invalidaccesstoken", "accesstokenexpired", "sessionexpired", "invalidsession",
            "illegalrefreshtoken", "invalidrefreshtoken", "refreshtokenexpired", "invalidcode", "codeexpired", "invalidauthcode");
    private static final Set<String> PERMISSION_CODES = Set.of(
            "insufficientpermission", "insufficientisvpermissions", "invalidappkey", "appkeynotexist", "isv.appkey-not-exists",
            "incompletesignature", "invalidsignature", "appwhiteiplimit", "invalidapipath", "apinotexist", "invalidapi");

    private AliExpressErrors() {
    }

    /**
     * @return null when the response is a success, otherwise the kind of failure
     */
    public static AliExpressException.Kind classify(String code, String message) {
        String c = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (c.isEmpty() || c.equals("0")) {
            return null;
        }
        if (RATE_LIMIT_CODES.contains(c) || m.contains("frequency exceeds") || m.contains("call limit")
                || m.contains("too many requests") || m.contains("current limiting")) {
            return AliExpressException.Kind.RATE_LIMITED;
        }
        if (TOKEN_CODES.contains(c) || (m.contains("token") && (m.contains("invalid") || m.contains("expired") || m.contains("illegal")))) {
            return AliExpressException.Kind.TOKEN_INVALID;
        }
        if (PERMISSION_CODES.contains(c) || m.contains("permission") || m.contains("signature") || m.contains("appkey")) {
            return AliExpressException.Kind.PERMISSION;
        }
        return AliExpressException.Kind.API_ERROR;
    }

    /** Reads the error code from a response body, wherever AliExpress put it. */
    public static String code(JsonNode body) {
        if (body == null) {
            return null;
        }
        JsonNode err = body.path("error_response");
        if (err.isObject()) {
            String c = err.path("code").asText("");
            return c.isEmpty() ? "error_response" : c;
        }
        return body.path("code").asText(null);
    }

    public static String message(JsonNode body) {
        if (body == null) {
            return null;
        }
        JsonNode err = body.path("error_response");
        JsonNode src = err.isObject() ? err : body;
        for (String f : new String[]{"message", "msg", "sub_msg", "error_msg"}) {
            String v = src.path(f).asText("");
            if (!v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    public static String friendly(AliExpressException.Kind kind) {
        return switch (kind) {
            case NOT_CONFIGURED -> "AliExpress isn't set up on this server yet. The admin needs to add the AliExpress app key and secret.";
            case NOT_CONNECTED -> "AliExpress isn't connected yet. The admin needs to connect an AliExpress account first.";
            case TOKEN_INVALID -> "The AliExpress connection has expired. The admin needs to reconnect it.";
            case RATE_LIMITED -> "AliExpress is busy right now. Please try again in a minute.";
            case NOT_FOUND -> "AliExpress says this product isn't available for dropshipping. It may have been removed, "
                    + "be offline, or not ship to this country.";
            case NETWORK -> "Couldn't reach AliExpress. Please try again in a minute.";
            case PERMISSION -> "The AliExpress app isn't allowed to use this feature. The admin should check that the "
                    + "Dropshipping API category is approved and the app key and secret are correct.";
            case API_ERROR -> "AliExpress rejected the request. Please try again later.";
        };
    }
}

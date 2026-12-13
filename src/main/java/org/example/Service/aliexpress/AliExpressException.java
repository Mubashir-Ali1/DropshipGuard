package org.example.Service.aliexpress;

/**
 * A failed AliExpress call, sorted into a kind so callers can react (retry, show stale data, ask the admin
 * to reconnect) and users get a message they can act on. The raw AliExpress code is kept for the logs.
 */
public class AliExpressException extends RuntimeException {

    public enum Kind {
        /** App key / secret not set on the server. */
        NOT_CONFIGURED,
        /** No AliExpress account connected yet. */
        NOT_CONNECTED,
        /** The connection expired or was rejected: an admin must reconnect. */
        TOKEN_INVALID,
        /** Throttled by AliExpress ("frequency exceeds the limit"); still throttled after retries. */
        RATE_LIMITED,
        /** Product doesn't exist, is offline, or isn't available for dropshipping to that country. */
        NOT_FOUND,
        /** Network problem or timeout talking to AliExpress. */
        NETWORK,
        /** The app isn't allowed to use this API (category not approved, wrong key, signature...). */
        PERMISSION,
        /** Anything else AliExpress rejected. */
        API_ERROR
    }

    private final Kind kind;
    private final String aeCode;

    public AliExpressException(Kind kind, String message) {
        this(kind, message, null, null);
    }

    public AliExpressException(Kind kind, String message, String aeCode, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.aeCode = aeCode;
    }

    public Kind getKind() {
        return kind;
    }

    public String getAeCode() {
        return aeCode;
    }

    /** True when trying again shortly may succeed. */
    public boolean isTemporary() {
        return kind == Kind.RATE_LIMITED || kind == Kind.NETWORK;
    }

    /** True when an admin has to fix the connection or settings. */
    public boolean needsAdmin() {
        return kind == Kind.NOT_CONFIGURED || kind == Kind.NOT_CONNECTED || kind == Kind.TOKEN_INVALID || kind == Kind.PERMISSION;
    }
}

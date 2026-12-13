package org.example.common;

import lombok.Getter;

/**
 * Not signed in (401) or not allowed (403). Unlike {@link BusinessException} this goes out with the real HTTP
 * status, so the browser can send the user to the sign-in page from one place.
 */
@Getter
public class AuthException extends RuntimeException {

    private final int status;

    public AuthException(int status, String message) {
        super(message);
        this.status = status;
    }

    public static AuthException unauthorized(String message) {
        return new AuthException(401, message);
    }

    public static AuthException forbidden(String message) {
        return new AuthException(403, message);
    }
}

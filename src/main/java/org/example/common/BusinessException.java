package org.example.common;

import lombok.Getter;

/**
 * A rule violation that should reach the caller as a {@link CommonView} with the given code.
 * Thrown inside transactions so that everything done so far is rolled back.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final int code;

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
    }

    public static BusinessException badRequest(String message) {
        return new BusinessException(400, message);
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(404, message);
    }

    public static BusinessException conflict(String message) {
        return new BusinessException(409, message);
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(403, message);
    }
}

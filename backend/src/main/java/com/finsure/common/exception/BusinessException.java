package com.finsure.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Base class for expected, user-facing business errors.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public BusinessException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static BusinessException badRequest(String code, String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static BusinessException notFound(String entity) {
        return new BusinessException(HttpStatus.NOT_FOUND, "NOT_FOUND", entity + " not found");
    }

    public static BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
    }

    public static BusinessException limitExceeded(String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PLAN_LIMIT_EXCEEDED", message);
    }
}

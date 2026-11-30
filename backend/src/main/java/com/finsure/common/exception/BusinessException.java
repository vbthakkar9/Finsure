package com.finsure.common.exception;

import com.finsure.common.api.ApiError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * Base class for expected, user-facing business errors. An error may name the request field it
 * concerns, so forms can show it next to the input.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final String code;
    private final HttpStatus status;
    private final List<ApiError.FieldError> fieldErrors;

    public BusinessException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of());
    }

    public BusinessException(HttpStatus status, String code, String message, List<ApiError.FieldError> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
    }

    public static BusinessException badRequest(String code, String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, code, message);
    }

    /** A bad request about one field of the request body. */
    public static BusinessException badRequest(String code, String field, String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, code, message, List.of(new ApiError.FieldError(field, message)));
    }

    public static BusinessException notFound(String entity) {
        return new BusinessException(HttpStatus.NOT_FOUND, "NOT_FOUND", entity + " not found");
    }

    public static BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }

    /** A conflict (e.g. a duplicate value) about one field of the request body. */
    public static BusinessException conflict(String code, String field, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message, List.of(new ApiError.FieldError(field, message)));
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
    }

    public static BusinessException limitExceeded(String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PLAN_LIMIT_EXCEEDED", message);
    }
}

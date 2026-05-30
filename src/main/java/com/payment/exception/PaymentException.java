package com.payment.exception;

import org.springframework.http.HttpStatus;

/**
 * Base exception for all payment orchestration errors.
 * Subclasses map to specific HTTP status codes via {@link GlobalExceptionHandler}.
 */
public class PaymentException extends RuntimeException {

    private final String errorCode;
    private final HttpStatus httpStatus;

    public PaymentException(String errorCode, String message, HttpStatus httpStatus) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public PaymentException(String errorCode, String message, HttpStatus httpStatus, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}

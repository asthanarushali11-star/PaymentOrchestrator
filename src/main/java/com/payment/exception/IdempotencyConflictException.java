package com.payment.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an idempotency key is reused with a different request payload,
 * or when a concurrent request with the same key is already being processed.
 *
 * <p>Results in HTTP 409 Conflict.
 */
public class IdempotencyConflictException extends PaymentException {

    public IdempotencyConflictException(String idempotencyKey, String reason) {
        super(
            "IDEMPOTENCY_CONFLICT",
            "Idempotency key conflict [" + idempotencyKey + "]: " + reason,
            HttpStatus.CONFLICT
        );
    }
}

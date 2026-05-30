package com.payment.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a payment record cannot be found by the given identifier.
 * Results in HTTP 404 Not Found.
 */
public class PaymentNotFoundException extends PaymentException {

    public PaymentNotFoundException(String paymentId) {
        super(
            "PAYMENT_NOT_FOUND",
            "Payment not found for id: " + paymentId,
            HttpStatus.NOT_FOUND
        );
    }
}

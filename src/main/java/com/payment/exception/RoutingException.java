package com.payment.exception;

import com.payment.model.enums.PaymentMethod;
import org.springframework.http.HttpStatus;

/**
 * Thrown by the routing engine when no eligible provider can be found
 * for the requested payment method.
 *
 * <p>Results in HTTP 422 Unprocessable Entity.
 */
public class RoutingException extends PaymentException {

    public RoutingException(PaymentMethod method) {
        super(
            "NO_PROVIDER_AVAILABLE",
            "No eligible payment provider found for method: " + method.name(),
            HttpStatus.UNPROCESSABLE_ENTITY
        );
    }

    public RoutingException(String message) {
        super("ROUTING_ERROR", message, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}

package com.payment.model.enums;

/**
 * Represents all possible lifecycle states of a payment.
 * Transitions follow a strict state machine enforced by PaymentService.
 *
 * <pre>
 *  INITIATED → PROCESSING → SUCCESS
 *                         → RETRYING → SUCCESS
 *                                    → FAILED
 *                         → FAILED
 * </pre>
 */
public enum PaymentStatus {

    /** Payment record created; provider call not yet attempted. */
    INITIATED,

    /** Provider call is in-flight. */
    PROCESSING,

    /** At least one provider returned a successful response. */
    SUCCESS,

    /** A transient error occurred; a retry will be attempted. */
    RETRYING,

    /** All providers exhausted without success. */
    FAILED,

    /** Payment was cancelled before processing. */
    CANCELLED,

    /** Successful payment that was subsequently refunded. */
    REFUNDED
}

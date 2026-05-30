package com.payment.model.enums;

/**
 * Supported payment methods.
 * Each method maps to one or more {@link ProviderCode}s via the routing engine.
 */
public enum PaymentMethod {

    /** Credit / debit card payments. */
    CARD,

    /** Unified Payments Interface (India). */
    UPI,

    /** Digital wallet (e.g., Walmart Pay). */
    WALLET,

    /** Internet / net banking. */
    NET_BANKING
}

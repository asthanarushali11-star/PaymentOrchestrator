package com.payment.model.enums;

import java.util.Set;

/**
 * Identifies each external payment provider connector.
 * Each code is linked to the payment methods it supports.
 */
public enum ProviderCode {

    /** Stripe — supports CARD payments. */
    STRIPE(Set.of(PaymentMethod.CARD)),

    /** Razorpay — supports CARD, UPI, NET_BANKING. */
    RAZORPAY(Set.of(PaymentMethod.CARD, PaymentMethod.UPI, PaymentMethod.NET_BANKING)),

    /** Google Pay — UPI only. */
    GOOGLE_PAY(Set.of(PaymentMethod.UPI)),

    /** PhonePe — UPI and WALLET. */
    PHONE_PE(Set.of(PaymentMethod.UPI, PaymentMethod.WALLET));

    private final Set<PaymentMethod> supportedMethods;

    ProviderCode(Set<PaymentMethod> supportedMethods) {
        this.supportedMethods = supportedMethods;
    }

    public Set<PaymentMethod> getSupportedMethods() {
        return supportedMethods;
    }

    public boolean supports(PaymentMethod method) {
        return supportedMethods.contains(method);
    }
}

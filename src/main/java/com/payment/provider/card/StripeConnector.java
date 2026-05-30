package com.payment.provider.card;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Stripe payment provider connector.
 *
 * <p>Supports: {@link PaymentMethod#CARD}
 *
 * <h3>Production integration note</h3>
 * Replace the stub logic with the official Stripe Java SDK:
 * <pre>
 *   Stripe.apiKey = stripeSecretKey;
 *   PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
 *       .setAmount(amount.movePointRight(2).longValue())
 *       .setCurrency(currency.toLowerCase())
 *       .setIdempotencyKey(idempotencyKey)
 *       ...build();
 *   PaymentIntent intent = PaymentIntent.create(params);
 * </pre>
 */
@Slf4j
@Component
public class StripeConnector implements PaymentProvider {

    @Override
    public ProviderCode getProviderCode() {
        return ProviderCode.STRIPE;
    }

    @Override
    public ProviderResponse charge(ProviderRequest request) {
        long start = System.currentTimeMillis();

        log.info("[STRIPE] Initiating charge for paymentId={}, amount={} {}",
                request.getPaymentId(), request.getAmount(), request.getCurrency());

        try {
            // ── Stub: simulate Stripe API call ─────────────────────────────
            // In production: call Stripe SDK here
            simulateNetworkCall(request);

            String stripeTransactionId = "stripe_" + UUID.randomUUID().toString().replace("-", "");
            long duration = System.currentTimeMillis() - start;

            log.info("[STRIPE] Charge successful. txId={}, duration={}ms", stripeTransactionId, duration);
            return ProviderResponse.success(ProviderCode.STRIPE, stripeTransactionId,
                    "Payment processed successfully via Stripe", duration);

        } catch (StripeSimulatedTransientException e) {
            long duration = System.currentTimeMillis() - start;
            log.warn("[STRIPE] Transient error for paymentId={}: {}", request.getPaymentId(), e.getMessage());
            return ProviderResponse.transientFailure(ProviderCode.STRIPE, e.getMessage(), duration);

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("[STRIPE] Permanent failure for paymentId={}: {}", request.getPaymentId(), e.getMessage(), e);
            return ProviderResponse.permanentFailure(ProviderCode.STRIPE, e.getMessage(), duration);
        }
    }

    /**
     * Stub: simulates a real Stripe network call.
     * Remove and replace with actual Stripe SDK call in production.
     */
    private void simulateNetworkCall(ProviderRequest request) {
        validateCardDetails(request);
        // Deterministic test simulation: amounts ending in .13 simulate transient failure
        if (request.getAmount() != null &&
            request.getAmount().stripTrailingZeros().toPlainString().endsWith("13")) {
            throw new StripeSimulatedTransientException("Simulated transient network error from Stripe");
        }
    }

    private void validateCardDetails(ProviderRequest request) {
        if (request.getCardNumber() == null || request.getCardNumber().isBlank()) {
            throw new IllegalArgumentException("Card number is required for CARD payments");
        }
        if (request.getExpiryMonth() == null || request.getExpiryYear() == null) {
            throw new IllegalArgumentException("Card expiry date is required for CARD payments");
        }
    }

    // ── Internal simulation exceptions (not part of production code) ──────────
    private static class StripeSimulatedTransientException extends RuntimeException {
        StripeSimulatedTransientException(String message) {
            super(message);
        }
    }
}

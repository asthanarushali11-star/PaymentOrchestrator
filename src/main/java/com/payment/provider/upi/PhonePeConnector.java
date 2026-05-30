package com.payment.provider.upi;

import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * PhonePe payment provider connector.
 *
 * <p>Supports: {@link com.payment.model.enums.PaymentMethod#UPI},
 * {@link com.payment.model.enums.PaymentMethod#WALLET}
 *
 * <h3>Production integration note</h3>
 * Use PhonePe's PG SDK / REST API with SHA-256 HMAC request signing.
 */
@Slf4j
@Component
public class PhonePeConnector implements PaymentProvider {

    @Override
    public ProviderCode getProviderCode() {
        return ProviderCode.PHONE_PE;
    }

    @Override
    public ProviderResponse charge(ProviderRequest request) {
        long start = System.currentTimeMillis();

        log.info("[PHONE_PE] Initiating payment for paymentId={}, method={}, amount={} {}",
                request.getPaymentId(), request.getPaymentMethod(),
                request.getAmount(), request.getCurrency());

        try {
            validateRequest(request);

            // ── Stub: simulate PhonePe API call ────────────────────────────
            String ppTxnId = "PPE" + UUID.randomUUID().toString().replace("-", "").toUpperCase().substring(0, 18);
            long duration = System.currentTimeMillis() - start;

            log.info("[PHONE_PE] Payment successful. txnId={}, duration={}ms", ppTxnId, duration);
            return ProviderResponse.success(ProviderCode.PHONE_PE, ppTxnId,
                    "Payment processed via PhonePe", duration);

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("[PHONE_PE] Failure for paymentId={}: {}", request.getPaymentId(), e.getMessage(), e);
            return ProviderResponse.permanentFailure(ProviderCode.PHONE_PE, e.getMessage(), duration);
        }
    }

    private void validateRequest(ProviderRequest request) {
        switch (request.getPaymentMethod()) {
            case UPI -> {
                if (request.getUpiVpa() == null || request.getUpiVpa().isBlank()) {
                    throw new IllegalArgumentException("UPI VPA is required for PhonePe UPI payment");
                }
            }
            case WALLET -> log.debug("[PHONE_PE] Wallet payment — no additional details required");
            default -> throw new IllegalArgumentException(
                    "[PHONE_PE] Unsupported payment method: " + request.getPaymentMethod());
        }
    }
}

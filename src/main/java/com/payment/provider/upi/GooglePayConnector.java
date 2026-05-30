package com.payment.provider.upi;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Google Pay (UPI) payment provider connector.
 *
 * <p>Supports: {@link PaymentMethod#UPI}
 *
 * <h3>Production integration note</h3>
 * Integrate with Google Pay Business API or UPI payment gateway that Google Pay routes through.
 */
@Slf4j
@Component
public class GooglePayConnector implements PaymentProvider {

    @Override
    public ProviderCode getProviderCode() {
        return ProviderCode.GOOGLE_PAY;
    }

    @Override
    public ProviderResponse charge(ProviderRequest request) {
        long start = System.currentTimeMillis();

        log.info("[GOOGLE_PAY] Initiating UPI collect for paymentId={}, vpa={}, amount={} {}",
                request.getPaymentId(), maskVpa(request.getUpiVpa()),
                request.getAmount(), request.getCurrency());

        try {
            validateUpiDetails(request);

            // ── Stub: simulate Google Pay UPI collect API ──────────────────
            String gpayTxnId = "GPAY" + UUID.randomUUID().toString().replace("-", "").toUpperCase().substring(0, 16);
            long duration = System.currentTimeMillis() - start;

            log.info("[GOOGLE_PAY] UPI collect successful. txnId={}, duration={}ms", gpayTxnId, duration);
            return ProviderResponse.success(ProviderCode.GOOGLE_PAY, gpayTxnId,
                    "UPI payment processed via Google Pay", duration);

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("[GOOGLE_PAY] Failure for paymentId={}: {}", request.getPaymentId(), e.getMessage(), e);
            return ProviderResponse.transientFailure(ProviderCode.GOOGLE_PAY, e.getMessage(), duration);
        }
    }

    private void validateUpiDetails(ProviderRequest request) {
        if (request.getUpiVpa() == null || request.getUpiVpa().isBlank()) {
            throw new IllegalArgumentException("UPI VPA is required for Google Pay payments");
        }
        if (!request.getUpiVpa().contains("@")) {
            throw new IllegalArgumentException("Invalid UPI VPA format: " + maskVpa(request.getUpiVpa()));
        }
    }

    /** Masks the VPA for safe logging (shows only the handle part). */
    private String maskVpa(String vpa) {
        if (vpa == null) return null;
        int atIndex = vpa.indexOf('@');
        if (atIndex <= 0) return "***";
        return "***" + vpa.substring(atIndex);
    }
}

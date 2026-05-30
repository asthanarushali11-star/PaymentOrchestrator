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
 * Razorpay payment provider connector.
 *
 * <p>Supports: {@link PaymentMethod#CARD}, {@link PaymentMethod#UPI},
 * {@link PaymentMethod#NET_BANKING}
 *
 * <h3>Production integration note</h3>
 * Replace the stub with the Razorpay Java SDK:
 * <pre>
 *   RazorpayClient razorpay = new RazorpayClient(keyId, keySecret);
 *   JSONObject orderRequest = new JSONObject();
 *   orderRequest.put("amount", amountInPaise);
 *   orderRequest.put("currency", currency);
 *   Order order = razorpay.orders.create(orderRequest);
 * </pre>
 */
@Slf4j
@Component
public class RazorpayConnector implements PaymentProvider {

    @Override
    public ProviderCode getProviderCode() {
        return ProviderCode.RAZORPAY;
    }

    @Override
    public ProviderResponse charge(ProviderRequest request) {
        long start = System.currentTimeMillis();

        log.info("[RAZORPAY] Initiating charge for paymentId={}, method={}, amount={} {}",
                request.getPaymentId(), request.getPaymentMethod(),
                request.getAmount(), request.getCurrency());

        try {
            validateRequest(request);

            // ── Stub: simulate Razorpay API call ───────────────────────────
            String razorpayOrderId = "order_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            long duration = System.currentTimeMillis() - start;

            log.info("[RAZORPAY] Charge successful. orderId={}, duration={}ms", razorpayOrderId, duration);
            return ProviderResponse.success(ProviderCode.RAZORPAY, razorpayOrderId,
                    "Payment processed via Razorpay", duration);

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("[RAZORPAY] Failure for paymentId={}: {}", request.getPaymentId(), e.getMessage(), e);
            return ProviderResponse.transientFailure(ProviderCode.RAZORPAY, e.getMessage(), duration);
        }
    }

    private void validateRequest(ProviderRequest request) {
        if (PaymentMethod.CARD.equals(request.getPaymentMethod())) {
            if (request.getCardNumber() == null || request.getCardNumber().isBlank()) {
                throw new IllegalArgumentException("[RAZORPAY] Card number required for CARD payment");
            }
        } else if (PaymentMethod.UPI.equals(request.getPaymentMethod())) {
            if (request.getUpiVpa() == null || request.getUpiVpa().isBlank()) {
                throw new IllegalArgumentException("[RAZORPAY] UPI VPA required for UPI payment");
            }
        }
    }
}

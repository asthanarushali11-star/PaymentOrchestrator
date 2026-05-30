package com.payment.provider;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.request.CreatePaymentRequest;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Provider-agnostic payment request passed to every {@link PaymentProvider} connector.
 *
 * <p>Translates the raw {@link CreatePaymentRequest} into a normalised form so
 * that connector implementations only need to understand this single contract.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProviderRequest {

    /** Internal payment identifier assigned by the orchestrator. */
    private String paymentId;

    /** Merchant identifier for multi-tenancy context. */
    private String merchantId;

    /** Amount to charge. */
    private BigDecimal amount;

    /** ISO 4217 currency code. */
    private String currency;

    /** Payment method being used. */
    private PaymentMethod paymentMethod;

    /** Idempotency key forwarded to the provider (prevents provider-side duplicates). */
    private String idempotencyKey;

    // ── Card ─────────────────────────────────────────────────────────────────
    private String cardNumber;
    private Integer expiryMonth;
    private Integer expiryYear;
    private String cardHolderName;

    // ── UPI ──────────────────────────────────────────────────────────────────
    private String upiVpa;

    // ── Customer ─────────────────────────────────────────────────────────────
    private String customerName;
    private String customerEmail;
    private String customerPhone;

    /** Pass-through metadata from the original request. */
    private Map<String, String> metadata;

    /**
     * Factory method to build a {@link ProviderRequest} from the original request and assigned IDs.
     */
    public static ProviderRequest from(String paymentId,
                                       String idempotencyKey,
                                       CreatePaymentRequest req) {
        ProviderRequestBuilder builder = ProviderRequest.builder()
                .paymentId(paymentId)
                .idempotencyKey(idempotencyKey)
                .merchantId(req.getMerchantId())
                .amount(req.getAmount())
                .currency(req.getCurrency())
                .paymentMethod(req.getPaymentMethod())
                .metadata(req.getMetadata());

        if (req.getPaymentDetails() != null) {
            CreatePaymentRequest.PaymentDetails d = req.getPaymentDetails();
            builder.cardNumber(d.getCardNumber())
                   .expiryMonth(d.getExpiryMonth())
                   .expiryYear(d.getExpiryYear())
                   .cardHolderName(d.getCardHolderName())
                   .upiVpa(d.getUpiVpa());
        }

        if (req.getCustomer() != null) {
            CreatePaymentRequest.CustomerInfo c = req.getCustomer();
            builder.customerName(c.getName())
                   .customerEmail(c.getEmail())
                   .customerPhone(c.getPhone());
        }

        return builder.build();
    }
}

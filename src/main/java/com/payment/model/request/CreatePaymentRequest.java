package com.payment.model.request;

import com.payment.model.enums.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Request body for the Create Payment API.
 *
 * <p>The caller must also supply the {@code Idempotency-Key} request header
 * (a client-generated UUID) to guarantee exactly-once processing.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class CreatePaymentRequest {

    /**
     * Unique merchant / tenant identifier.
     */
    @NotBlank(message = "merchantId is required")
    @Size(max = 64, message = "merchantId must not exceed 64 characters")
    private String merchantId;

    /**
     * Merchant's own reference for this payment (e.g., order ID).
     */
    @NotBlank(message = "merchantReference is required")
    @Size(max = 128, message = "merchantReference must not exceed 128 characters")
    private String merchantReference;

    /**
     * Payment amount. Must be a positive value with at most 2 decimal places.
     */
    @NotNull(message = "amount is required")
    @DecimalMin(value = "0.01", message = "amount must be greater than 0")
    @Digits(integer = 12, fraction = 2, message = "amount must have at most 12 integer and 2 fraction digits")
    private BigDecimal amount;

    /**
     * ISO 4217 currency code (e.g., USD, INR).
     */
    @NotBlank(message = "currency is required")
    @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a valid 3-letter ISO 4217 code")
    private String currency;

    /**
     * Payment method to use for routing.
     */
    @NotNull(message = "paymentMethod is required")
    private PaymentMethod paymentMethod;

    /**
     * Optional: force a specific provider instead of using the routing engine.
     * If absent, the routing engine selects the best provider automatically.
     */
    private String preferredProvider;

    /**
     * Method-specific payment details (card data, UPI VPA, etc.).
     */
    @NotNull(message = "paymentDetails is required")
    @Valid
    private PaymentDetails paymentDetails;

    /**
     * Customer information (used for fraud checks and provider enrichment).
     */
    @Valid
    private CustomerInfo customer;

    /**
     * Arbitrary key/value metadata forwarded to the provider and stored on the record.
     */
    private java.util.Map<String, String> metadata;

    // ──────────────────────────────────────────────────────────────────────────
    // Nested DTOs
    // ──────────────────────────────────────────────────────────────────────────

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentDetails {

        // ── Card fields ──────────────────────────────────────────────────────
        /** Tokenised card number (PAN). Never log or persist raw. */
        private String cardNumber;

        /** Card expiry month (1-12). */
        @Min(value = 1) @Max(value = 12)
        private Integer expiryMonth;

        /** 4-digit expiry year. */
        @Min(value = 2024)
        private Integer expiryYear;

        /** Cardholder name as it appears on the card. */
        private String cardHolderName;

        // ── UPI fields ───────────────────────────────────────────────────────
        /** Virtual Payment Address (e.g., user@okaxis). */
        @Pattern(regexp = "^[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+$",
                 message = "upiVpa must be a valid VPA")
        private String upiVpa;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CustomerInfo {

        @NotBlank(message = "customer.name is required when customer block is present")
        private String name;

        @Email(message = "customer.email must be a valid email address")
        private String email;

        @Pattern(regexp = "^\\+?[1-9]\\d{6,14}$", message = "customer.phone must be a valid E.164 number")
        private String phone;
    }
}

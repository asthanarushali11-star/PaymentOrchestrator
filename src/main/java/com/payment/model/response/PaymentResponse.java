package com.payment.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Unified payment response returned to callers for both create and fetch operations.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PaymentResponse {

    /** Orchestrator-generated unique payment identifier. */
    private String paymentId;

    /** Echoed back from the request for client-side reconciliation. */
    private String merchantReference;

    /** Current lifecycle status of the payment. */
    private PaymentStatus status;

    /** Transacted amount. */
    private BigDecimal amount;

    /** ISO 4217 currency code. */
    private String currency;

    /** Payment method used. */
    private PaymentMethod paymentMethod;

    /** Provider that ultimately processed the payment. */
    private ProviderCode processedBy;

    /** Provider's own transaction reference (for dispute resolution). */
    private String providerTransactionId;

    /** ISO 8601 timestamp when the payment was created. */
    private Instant createdAt;

    /** ISO 8601 timestamp of the last status update. */
    private Instant updatedAt;

    /** Human-readable message (e.g., failure reason). */
    private String message;

    /** Idempotency key that was used for this request. */
    private String idempotencyKey;

    /** Whether this response was served from the idempotency cache (replay). */
    private boolean cachedResponse;

    /** Ordered list of providers attempted (for observability). */
    private List<ProviderAttempt> providerAttempts;

    // ──────────────────────────────────────────────────────────────────────────
    // Nested: per-provider attempt detail
    // ──────────────────────────────────────────────────────────────────────────

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ProviderAttempt {
        private ProviderCode provider;
        private int attemptNumber;
        private PaymentStatus outcome;
        private String failureReason;
        private long durationMs;
    }
}

package com.payment.provider;

import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Normalised response returned by every {@link PaymentProvider} connector.
 *
 * <p>Each connector translates its provider-specific response format into this
 * uniform structure so the orchestrator can handle all providers identically.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProviderResponse {

    /** The provider that produced this response. */
    private ProviderCode provider;

    /** Provider's own transaction reference (used for disputes / reconciliation). */
    private String providerTransactionId;

    /** Normalised outcome status. */
    private PaymentStatus status;

    /** Whether the error is transient and eligible for retry. */
    private boolean retryable;

    /** Human-readable response message from the provider. */
    private String message;

    /** Raw HTTP status code returned by the provider API. */
    private int rawHttpStatus;

    /** Elapsed milliseconds for the provider call (observability). */
    private long durationMs;

    // ─── Factory helpers ──────────────────────────────────────────────────────

    public static ProviderResponse success(ProviderCode provider,
                                           String transactionId,
                                           String message,
                                           long durationMs) {
        return ProviderResponse.builder()
                .provider(provider)
                .providerTransactionId(transactionId)
                .status(PaymentStatus.SUCCESS)
                .retryable(false)
                .message(message)
                .durationMs(durationMs)
                .build();
    }

    public static ProviderResponse transientFailure(ProviderCode provider,
                                                    String message,
                                                    long durationMs) {
        return ProviderResponse.builder()
                .provider(provider)
                .status(PaymentStatus.FAILED)
                .retryable(true)
                .message(message)
                .durationMs(durationMs)
                .build();
    }

    public static ProviderResponse permanentFailure(ProviderCode provider,
                                                    String message,
                                                    long durationMs) {
        return ProviderResponse.builder()
                .provider(provider)
                .status(PaymentStatus.FAILED)
                .retryable(false)
                .message(message)
                .durationMs(durationMs)
                .build();
    }

    public boolean isSuccess() {
        return PaymentStatus.SUCCESS.equals(status);
    }
}

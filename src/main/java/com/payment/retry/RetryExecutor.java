package com.payment.retry;

import com.payment.config.RetryProperties;
import com.payment.exception.PaymentException;
import com.payment.exception.ProviderException;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.response.PaymentResponse;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRegistry;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Orchestrates retry and failover logic across an ordered list of payment providers.
 *
 * <h3>Retry Strategy</h3>
 * <pre>
 *   For each provider in the ordered list:
 *     attempt 1 → success? return ✓
 *                → transient error? wait (exponential backoff) → retry
 *     attempt 2 → success? return ✓
 *                → transient error? wait → retry
 *     attempt N → failure? failover to next provider ↓
 *   All providers exhausted → throw PaymentException(ALL_PROVIDERS_FAILED)
 * </pre>
 *
 * <h3>Backoff</h3>
 * Delay = min(initialBackoffMs * 2^(attempt-1), maxBackoffMs) when exponential=true,
 * else fixed initialBackoffMs delay.
 *
 * <p>The {@code onStatusChange} callback allows the caller to persist state machine
 * transitions (PROCESSING → RETRYING) in real-time during retry loops.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RetryExecutor {

    private final RetryProperties retryProperties;
    private final ProviderRegistry providerRegistry;

    /**
     * Executes the payment against the provider list with retry and failover.
     *
     * @param request          normalised provider request
     * @param orderedProviders providers to try in order (from routing engine)
     * @param onStatusChange   callback invoked on each status transition (for DB updates)
     * @return the successful {@link ProviderResponse}
     * @throws PaymentException if all providers and all retries are exhausted
     */
    public ExecutionResult execute(ProviderRequest request,
                                   List<ProviderCode> orderedProviders,
                                   Consumer<PaymentStatus> onStatusChange) {

        List<PaymentResponse.ProviderAttempt> attempts = new ArrayList<>();
        int globalAttempt = 0;

        for (ProviderCode providerCode : orderedProviders) {
            PaymentProvider provider = providerRegistry.getProvider(providerCode);

            for (int attempt = 1; attempt <= retryProperties.getMaxAttempts(); attempt++) {
                globalAttempt++;
                log.info("[RetryExecutor] Attempt {}/{} on provider [{}] for paymentId={}",
                        attempt, retryProperties.getMaxAttempts(), providerCode, request.getPaymentId());

                // Signal PROCESSING before every charge attempt (including retries)
                onStatusChange.accept(PaymentStatus.PROCESSING);

                long start = System.currentTimeMillis();
                ProviderResponse response;

                try {
                    response = provider.charge(request);
                } catch (Exception ex) {
                    // Wrap unexpected connector exceptions as transient
                    long duration = System.currentTimeMillis() - start;
                    log.error("[RetryExecutor] Unexpected exception from provider [{}]: {}",
                            providerCode, ex.getMessage(), ex);
                    response = ProviderResponse.transientFailure(providerCode, ex.getMessage(), duration);
                }

                // Record attempt for observability
                attempts.add(PaymentResponse.ProviderAttempt.builder()
                        .provider(providerCode)
                        .attemptNumber(globalAttempt)
                        .outcome(response.getStatus())
                        .failureReason(response.isSuccess() ? null : response.getMessage())
                        .durationMs(response.getDurationMs())
                        .build());

                if (response.isSuccess()) {
                    log.info("[RetryExecutor] SUCCESS on provider [{}] attempt {}, txId={}",
                            providerCode, attempt, response.getProviderTransactionId());
                    return ExecutionResult.success(response, attempts);
                }

                log.warn("[RetryExecutor] Provider [{}] attempt {} FAILED (retryable={}): {}",
                        providerCode, attempt, response.isRetryable(), response.getMessage());

                if (!response.isRetryable()) {
                    log.info("[RetryExecutor] Non-retryable error from [{}] — failing over immediately", providerCode);
                    break;  // exit retry loop; failover to next provider
                }

                if (attempt < retryProperties.getMaxAttempts()) {
                    // Signal RETRYING after transient failure, before sleeping/retrying
                    onStatusChange.accept(PaymentStatus.RETRYING);
                    long backoff = computeBackoff(attempt);
                    log.debug("[RetryExecutor] Backing off for {}ms before retry {}", backoff, attempt + 1);
                    sleep(backoff);
                }
            }

            log.warn("[RetryExecutor] Provider [{}] exhausted ({} attempts) — failing over",
                    providerCode, retryProperties.getMaxAttempts());
        }

        // All providers exhausted
        log.error("[RetryExecutor] All {} providers failed for paymentId={}. Attempts: {}",
                orderedProviders.size(), request.getPaymentId(), attempts);
        onStatusChange.accept(PaymentStatus.FAILED);

        throw new PaymentException(
                "ALL_PROVIDERS_FAILED",
                "Payment processing failed: all providers exhausted after " + globalAttempt + " attempt(s). " +
                "Providers tried: " + orderedProviders,
                HttpStatus.BAD_GATEWAY
        );
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    /**
     * Computes the backoff duration for the given attempt number.
     * Uses exponential backoff capped at maxBackoffMs if configured.
     */
    private long computeBackoff(int attempt) {
        if (!retryProperties.isExponentialBackoff()) {
            return retryProperties.getInitialBackoffMs();
        }
        long backoff = retryProperties.getInitialBackoffMs() * (1L << (attempt - 1));
        return Math.min(backoff, retryProperties.getMaxBackoffMs());
    }

    private void sleep(long millis) {
        if (millis <= 0) return;
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[RetryExecutor] Sleep interrupted during backoff");
        }
    }

    // ─── Result wrapper ───────────────────────────────────────────────────────

    /**
     * Wraps the successful {@link ProviderResponse} together with the full attempt log.
     */
    public record ExecutionResult(
            ProviderResponse providerResponse,
            List<PaymentResponse.ProviderAttempt> attempts
    ) {
        public static ExecutionResult success(ProviderResponse response,
                                              List<PaymentResponse.ProviderAttempt> attempts) {
            return new ExecutionResult(response, List.copyOf(attempts));
        }
    }
}

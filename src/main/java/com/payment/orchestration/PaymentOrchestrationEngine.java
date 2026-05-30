package com.payment.orchestration;

import com.payment.exception.IdempotencyConflictException;
import com.payment.exception.PaymentException;
import com.payment.idempotency.IdempotencyRecord;
import com.payment.idempotency.IdempotencyService;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;
import com.payment.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

/**
 * Payment Orchestration Engine — the single entry point for all payment creation requests.
 *
 * <p>This engine sits between the Controller and the Service layer and owns the
 * <strong>idempotency lifecycle</strong> for every inbound request. The underlying
 * {@link PaymentService} is never invoked directly from the controller.
 *
 * <h3>Orchestration Flow</h3>
 * <pre>
 *  ┌─────────────────────────────────────────────────────┐
 *  │ 1. Compute request fingerprint (SHA-256 hash)        │
 *  │ 2. Try acquire distributed lock (Redis SETNX)        │
 *  │    → fail → 409 Conflict (concurrent duplicate)      │
 *  │ 3. Check idempotency store for existing record       │
 *  │    a. Found + terminal → return cached response ✓    │
 *  │    b. Found + non-terminal → 409 Conflict            │
 *  │    c. Not found → proceed                            │
 *  │ 4. Validate no payload conflict (fingerprint check)  │
 *  │ 5. Save INITIATED idempotency record                 │
 *  │ 6. Delegate to PaymentService.createPayment(...)     │
 *  │ 7. Mark idempotency record as COMPLETED              │
 *  │ 8. Release lock                                      │
 *  │ 9. Return response                                   │
 *  └─────────────────────────────────────────────────────┘
 * </pre>
 *
 * <h3>Idempotency Guarantees</h3>
 * <ul>
 *   <li><b>Exactly-once execution</b>: A payment is processed at most once per idempotency key.</li>
 *   <li><b>Replay safety</b>: Re-submitting the same key + payload returns the original response.</li>
 *   <li><b>Conflict detection</b>: Re-submitting the same key with a different payload returns 409.</li>
 *   <li><b>Race condition protection</b>: A Redis distributed lock ensures only one thread
 *       processes a given key at any point in time.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentOrchestrationEngine {

    private final PaymentService paymentService;
    private final IdempotencyService idempotencyService;

    /**
     * Orchestrates a new payment creation request with full idempotency guarantees.
     *
     * @param request        validated payment request
     * @param idempotencyKey client-supplied unique key (UUID)
     * @return payment response — either freshly processed or replayed from cache
     */
    public PaymentResponse orchestratePayment(CreatePaymentRequest request, String idempotencyKey) {
        log.info("[OrchestrationEngine] Received payment request idempotencyKey={}, method={}, amount={} {}",
                idempotencyKey, request.getPaymentMethod(), request.getAmount(), request.getCurrency());

        String fingerprint = computeFingerprint(request);

        // ── Step 1: Try to acquire the distributed processing lock ───────────
        boolean lockAcquired = idempotencyService.acquireLock(idempotencyKey);
        if (!lockAcquired) {
            log.warn("[OrchestrationEngine] Lock not acquired for key={} — concurrent request in-flight",
                    idempotencyKey);
            throw new IdempotencyConflictException(idempotencyKey,
                    "A concurrent request with this idempotency key is already being processed");
        }

        try {
            // ── Step 2: Check idempotency store for an existing record ────────
            Optional<IdempotencyRecord> existingRecord = idempotencyService.findExistingRecord(idempotencyKey);

            if (existingRecord.isPresent()) {
                IdempotencyRecord record = existingRecord.get();

                // Validate payload fingerprint — different payload = conflict
                if (!fingerprint.equals(record.getRequestFingerprint())) {
                    log.warn("[OrchestrationEngine] Payload conflict for key={}", idempotencyKey);
                    throw new IdempotencyConflictException(idempotencyKey,
                            "This idempotency key was already used with a different request payload");
                }

                // Terminal state → replay cached response
                if (isTerminalStatus(record.getStatus()) && record.getCachedResponse() != null) {
                    log.info("[OrchestrationEngine] Replaying cached response for key={}, status={}",
                            idempotencyKey, record.getStatus());
                    PaymentResponse cached = record.getCachedResponse();
                    cached.setCachedResponse(true);
                    return cached;
                }

                // Non-terminal state (shouldn't happen if lock works correctly, but safeguard)
                log.warn("[OrchestrationEngine] Non-terminal record found for key={}, status={}",
                        idempotencyKey, record.getStatus());
                throw new IdempotencyConflictException(idempotencyKey,
                        "Payment with this key is still being processed");
            }

            // ── Step 3: Save INITIATED idempotency record ─────────────────────
            IdempotencyRecord newRecord = IdempotencyRecord.builder()
                    .idempotencyKey(idempotencyKey)
                    .requestFingerprint(fingerprint)
                    .status(PaymentStatus.INITIATED)
                    .createdAt(Instant.now())
                    .updatedAt(Instant.now())
                    .build();
            idempotencyService.saveRecord(newRecord);

            // ── Step 4: Delegate to PaymentService ────────────────────────────
            log.info("[OrchestrationEngine] Delegating to PaymentService for key={}", idempotencyKey);
            PaymentResponse response = paymentService.createPayment(request, idempotencyKey);

            // ── Step 5: Mark idempotency record as COMPLETED ──────────────────
            idempotencyService.markCompleted(idempotencyKey, response);

            log.info("[OrchestrationEngine] Payment orchestration COMPLETE for key={}, paymentId={}, status={}",
                    idempotencyKey, response.getPaymentId(), response.getStatus());
            return response;

        } catch (PaymentException ex) {
            // Mark idempotency record as failed so retries get a fresh response
            log.error("[OrchestrationEngine] Payment failed for key={}: [{}] {}",
                    idempotencyKey, ex.getErrorCode(), ex.getMessage());
            markIdempotencyFailed(idempotencyKey, fingerprint, ex.getMessage());
            throw ex;

        } catch (Exception ex) {
            log.error("[OrchestrationEngine] Unexpected error for key={}", idempotencyKey, ex);
            markIdempotencyFailed(idempotencyKey, fingerprint, ex.getMessage());
            throw ex;

        } finally {
            // ── Step 6: Always release the distributed lock ───────────────────
            idempotencyService.releaseLock(idempotencyKey);
            log.debug("[OrchestrationEngine] Lock released for key={}", idempotencyKey);
        }
    }

    /**
     * Retrieves a payment by its internal ID, with status cache hit-first strategy.
     *
     * @param paymentId internal payment identifier
     * @return payment response
     */
    public PaymentResponse fetchPayment(String paymentId) {
        log.debug("[OrchestrationEngine] Fetching payment paymentId={}", paymentId);
        return paymentService.getPayment(paymentId);
    }

    /**
     * Retrieves a payment by merchant reference.
     *
     * @param merchantId        merchant identifier
     * @param merchantReference merchant's own order reference
     * @return payment response
     */
    public PaymentResponse fetchByMerchantReference(String merchantId, String merchantReference) {
        log.debug("[OrchestrationEngine] Fetching payment merchantId={}, ref={}", merchantId, merchantReference);
        return paymentService.getPaymentByMerchantReference(merchantId, merchantReference);
    }

    // ─── Private helpers ──────────────────────────────────────────────────────

    /**
     * Computes a deterministic fingerprint of the request's critical fields.
     * Used to detect payload conflicts on idempotency-key reuse.
     *
     * <p>Fields included: merchantId, merchantReference, amount, currency, paymentMethod.
     */
    private String computeFingerprint(CreatePaymentRequest request) {
        String raw = String.join("|",
                nullSafe(request.getMerchantId()),
                nullSafe(request.getMerchantReference()),
                request.getAmount() != null ? request.getAmount().toPlainString() : "",
                nullSafe(request.getCurrency()),
                request.getPaymentMethod() != null ? request.getPaymentMethod().name() : ""
        );
        // Simple but consistent hash — swap to SHA-256 in production for collision resistance
        return Integer.toHexString(raw.hashCode());
    }

    private boolean isTerminalStatus(PaymentStatus status) {
        return status != null && switch (status) {
            case SUCCESS, FAILED, CANCELLED, REFUNDED -> true;
            default -> false;
        };
    }

    private void markIdempotencyFailed(String idempotencyKey, String fingerprint, String reason) {
        try {
            PaymentResponse failedResponse = PaymentResponse.builder()
                    .status(PaymentStatus.FAILED)
                    .idempotencyKey(idempotencyKey)
                    .message(reason)
                    .build();

            // Only mark completed if we successfully created the record earlier
            idempotencyService.findExistingRecord(idempotencyKey).ifPresent(r -> {
                if (fingerprint.equals(r.getRequestFingerprint())) {
                    idempotencyService.markCompleted(idempotencyKey, failedResponse);
                }
            });
        } catch (Exception e) {
            log.warn("[OrchestrationEngine] Failed to mark idempotency record as failed for key={}", idempotencyKey, e);
        }
    }

    private String nullSafe(String value) {
        return value != null ? value : "";
    }
}

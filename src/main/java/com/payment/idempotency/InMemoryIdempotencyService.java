package com.payment.idempotency;

import com.payment.exception.IdempotencyConflictException;
import com.payment.model.response.PaymentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link IdempotencyService}.
 *
 * <p>Uses {@link ConcurrentHashMap} for thread-safe operations with no external
 * dependencies. Suitable for local development and integration testing when Redis
 * is not available.
 *
 * <p>Activate via {@code application.yml}:
 * <pre>
 *   payment:
 *     idempotency:
 *       provider: inmemory
 * </pre>
 *
 * <p><strong>Not suitable for production</strong> — state is lost on restart
 * and is not shared across multiple application instances.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "payment.idempotency.provider", havingValue = "inmemory")
public class InMemoryIdempotencyService implements IdempotencyService {

    /** Idempotency records keyed by idempotency key. */
    private final ConcurrentHashMap<String, IdempotencyRecord> store = new ConcurrentHashMap<>();

    /** Active processing locks keyed by idempotency key. */
    private final ConcurrentHashMap<String, Boolean> locks = new ConcurrentHashMap<>();

    /** Short-lived payment status cache keyed by paymentId. */
    private final ConcurrentHashMap<String, PaymentResponse> statusCache = new ConcurrentHashMap<>();

    // ── Lock operations ───────────────────────────────────────────────────────

    @Override
    public boolean acquireLock(String idempotencyKey) {
        // putIfAbsent is atomic — returns null only when the key was newly inserted
        boolean acquired = locks.putIfAbsent(idempotencyKey, Boolean.TRUE) == null;
        if (acquired) {
            log.debug("In-memory lock acquired for key [{}]", idempotencyKey);
        } else {
            log.warn("In-memory lock NOT acquired for key [{}] — concurrent request in-flight", idempotencyKey);
        }
        return acquired;
    }

    @Override
    public void releaseLock(String idempotencyKey) {
        locks.remove(idempotencyKey);
        log.debug("In-memory lock released for key [{}]", idempotencyKey);
    }

    // ── Record operations ─────────────────────────────────────────────────────

    @Override
    public Optional<IdempotencyRecord> findExistingRecord(String idempotencyKey) {
        return Optional.ofNullable(store.get(idempotencyKey));
    }

    @Override
    public void validateNoConflict(String idempotencyKey, String requestFingerprint) {
        findExistingRecord(idempotencyKey).ifPresent(existing -> {
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new IdempotencyConflictException(idempotencyKey,
                        "Request payload does not match the original request for this idempotency key");
            }
        });
    }

    @Override
    public void saveRecord(IdempotencyRecord record) {
        store.put(record.getIdempotencyKey(), record);
        log.debug("In-memory idempotency record saved for key [{}]", record.getIdempotencyKey());
    }

    @Override
    public void markCompleted(String idempotencyKey, PaymentResponse paymentResponse) {
        IdempotencyRecord record = store.computeIfAbsent(idempotencyKey, k ->
                IdempotencyRecord.builder()
                        .idempotencyKey(k)
                        .createdAt(Instant.now())
                        .build());

        record.setStatus(paymentResponse.getStatus());
        record.setCachedResponse(paymentResponse);
        record.setUpdatedAt(Instant.now());
        record.setPaymentId(paymentResponse.getPaymentId());

        log.info("In-memory idempotency record marked completed for key [{}], status [{}]",
                idempotencyKey, paymentResponse.getStatus());
    }

    // ── Payment status cache ──────────────────────────────────────────────────

    @Override
    public void cachePaymentStatus(String paymentId, PaymentResponse response) {
        statusCache.put(paymentId, response);
        log.debug("In-memory payment status cached for paymentId [{}]", paymentId);
    }

    @Override
    public Optional<PaymentResponse> getCachedPaymentStatus(String paymentId) {
        return Optional.ofNullable(statusCache.get(paymentId));
    }

    @Override
    public void evictPaymentStatusCache(String paymentId) {
        statusCache.remove(paymentId);
        log.debug("In-memory payment status cache evicted for paymentId [{}]", paymentId);
    }
}

package com.payment.idempotency;

import com.payment.model.response.PaymentResponse;

import java.util.Optional;

/**
 * Contract for idempotency-key lifecycle management.
 *
 * <p>Implementations must guarantee:
 * <ul>
 *   <li>Exactly-once execution — a payment with a given key is processed at most once.</li>
 *   <li>Concurrent-request safety — a distributed lock prevents race conditions.</li>
 *   <li>Conflict detection — reusing a key with a different payload returns an error.</li>
 * </ul>
 */
public interface IdempotencyService {

    /**
     * Attempts to acquire the distributed processing lock for this idempotency key.
     *
     * @param idempotencyKey client-supplied key
     * @return {@code true} if the lock was acquired (caller may proceed), {@code false} if
     *         another request is already holding the lock
     */
    boolean acquireLock(String idempotencyKey);

    /**
     * Releases the distributed lock held for this key.
     *
     * @param idempotencyKey client-supplied key
     */
    void releaseLock(String idempotencyKey);

    /**
     * Checks whether a completed {@link IdempotencyRecord} exists for this key.
     *
     * @param idempotencyKey client-supplied key
     * @return the cached record if present (replay scenario)
     */
    Optional<IdempotencyRecord> findExistingRecord(String idempotencyKey);

    /**
     * Validates that the incoming request does not conflict with a previously stored record.
     * Throws {@link com.payment.exception.IdempotencyConflictException} on conflict.
     *
     * @param idempotencyKey   client-supplied key
     * @param requestFingerprint hash of critical request fields
     */
    void validateNoConflict(String idempotencyKey, String requestFingerprint);

    /**
     * Stores a new idempotency record in the store (called at start of processing).
     *
     * @param record the record to store
     */
    void saveRecord(IdempotencyRecord record);

    /**
     * Updates the stored record with the final payment response once processing is complete.
     *
     * @param idempotencyKey  client-supplied key
     * @param paymentResponse the terminal response to cache
     */
    void markCompleted(String idempotencyKey, PaymentResponse paymentResponse);

    /**
     * Caches the current payment status for fast read-path lookups (short TTL).
     *
     * @param paymentId     internal payment identifier
     * @param response      current payment state
     */
    void cachePaymentStatus(String paymentId, PaymentResponse response);

    /**
     * Retrieves the cached payment status (may be absent if TTL has expired).
     *
     * @param paymentId internal payment identifier
     * @return cached response if present
     */
    Optional<PaymentResponse> getCachedPaymentStatus(String paymentId);

    /**
     * Evicts the payment status cache entry (called on state transitions).
     *
     * @param paymentId internal payment identifier
     */
    void evictPaymentStatusCache(String paymentId);
}

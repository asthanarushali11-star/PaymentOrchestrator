package com.payment.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payment.config.IdempotencyProperties;
import com.payment.exception.IdempotencyConflictException;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.response.PaymentResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis-backed implementation of {@link IdempotencyService}.
 *
 * <h3>Redis Key Design</h3>
 * <pre>
 *   payment:idempotency:{key}   → IdempotencyRecord JSON    TTL: 24 h (configurable)
 *   payment:lock:{key}          → lock token UUID           TTL: 30 s (configurable)
 *   payment:status:{paymentId}  → PaymentResponse JSON      TTL: 5 min (configurable)
 * </pre>
 *
 * <h3>Idempotency Flow</h3>
 * <pre>
 *   1. acquireLock  → SETNX on lock key (atomic)
 *   2. findExisting → GET idempotency key
 *   3. If found:
 *      a. terminal state  → return cached response (replay)
 *      b. in-flight state → 409 (lock held by concurrent request)
 *   4. If not found → process payment → markCompleted → releaseLock
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "payment.idempotency.provider", havingValue = "redis", matchIfMissing = true)
public class RedisIdempotencyService implements IdempotencyService {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final IdempotencyProperties props;

    // ── Lock operations ───────────────────────────────────────────────────────

    @Override
    public boolean acquireLock(String idempotencyKey) {
        String lockKey = props.getLockPrefix() + idempotencyKey;
        String lockToken = UUID.randomUUID().toString();

        // SETNX with TTL — atomic in Redis
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(lockKey, lockToken, Duration.ofSeconds(props.getLockTtlSeconds()));

        if (Boolean.TRUE.equals(acquired)) {
            log.debug("Idempotency lock acquired for key [{}]", idempotencyKey);
            return true;
        }
        log.warn("Idempotency lock NOT acquired for key [{}] — concurrent request in-flight", idempotencyKey);
        return false;
    }

    @Override
    public void releaseLock(String idempotencyKey) {
        String lockKey = props.getLockPrefix() + idempotencyKey;
        Boolean deleted = redisTemplate.delete(lockKey);
        if (Boolean.TRUE.equals(deleted)) {
            log.debug("Idempotency lock released for key [{}]", idempotencyKey);
        }
    }

    // ── Record operations ─────────────────────────────────────────────────────

    @Override
    public Optional<IdempotencyRecord> findExistingRecord(String idempotencyKey) {
        String storeKey = props.getKeyPrefix() + idempotencyKey;
        String json = redisTemplate.opsForValue().get(storeKey);

        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, IdempotencyRecord.class));
        } catch (JsonProcessingException e) {
            log.error("Failed to deserialise idempotency record for key [{}]", idempotencyKey, e);
            return Optional.empty();
        }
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
        String storeKey = props.getKeyPrefix() + record.getIdempotencyKey();
        try {
            String json = objectMapper.writeValueAsString(record);
            redisTemplate.opsForValue().set(storeKey, json,
                    Duration.ofHours(props.getTtlHours()));
            log.debug("Idempotency record saved for key [{}]", record.getIdempotencyKey());
        } catch (JsonProcessingException e) {
            log.error("Failed to serialise idempotency record for key [{}]", record.getIdempotencyKey(), e);
        }
    }

    @Override
    public void markCompleted(String idempotencyKey, PaymentResponse paymentResponse) {
        String storeKey = props.getKeyPrefix() + idempotencyKey;
        String json = redisTemplate.opsForValue().get(storeKey);

        IdempotencyRecord record;
        if (json != null) {
            try {
                record = objectMapper.readValue(json, IdempotencyRecord.class);
            } catch (JsonProcessingException e) {
                log.error("Failed to read existing record for markCompleted [{}]", idempotencyKey, e);
                record = IdempotencyRecord.builder()
                        .idempotencyKey(idempotencyKey)
                        .createdAt(Instant.now())
                        .build();
            }
        } else {
            record = IdempotencyRecord.builder()
                    .idempotencyKey(idempotencyKey)
                    .createdAt(Instant.now())
                    .build();
        }

        record.setStatus(paymentResponse.getStatus());
        record.setCachedResponse(paymentResponse);
        record.setUpdatedAt(Instant.now());
        record.setPaymentId(paymentResponse.getPaymentId());

        try {
            String updatedJson = objectMapper.writeValueAsString(record);
            redisTemplate.opsForValue().set(storeKey, updatedJson,
                    Duration.ofHours(props.getTtlHours()));
            log.info("Idempotency record marked completed for key [{}], status [{}]",
                    idempotencyKey, paymentResponse.getStatus());
        } catch (JsonProcessingException e) {
            log.error("Failed to serialise updated idempotency record for key [{}]", idempotencyKey, e);
        }
    }

    // ── Payment status cache ──────────────────────────────────────────────────

    @Override
    public void cachePaymentStatus(String paymentId, PaymentResponse response) {
        String cacheKey = props.getStatusCachePrefix() + paymentId;
        try {
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(cacheKey, json,
                    Duration.ofMinutes(props.getStatusCacheTtlMinutes()));
            log.debug("Payment status cached for paymentId [{}]", paymentId);
        } catch (JsonProcessingException e) {
            log.warn("Failed to cache payment status for paymentId [{}]", paymentId, e);
        }
    }

    @Override
    public Optional<PaymentResponse> getCachedPaymentStatus(String paymentId) {
        String cacheKey = props.getStatusCachePrefix() + paymentId;
        String json = redisTemplate.opsForValue().get(cacheKey);

        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, PaymentResponse.class));
        } catch (JsonProcessingException e) {
            log.warn("Failed to deserialise cached status for paymentId [{}]", paymentId, e);
            return Optional.empty();
        }
    }

    @Override
    public void evictPaymentStatusCache(String paymentId) {
        String cacheKey = props.getStatusCachePrefix() + paymentId;
        redisTemplate.delete(cacheKey);
        log.debug("Payment status cache evicted for paymentId [{}]", paymentId);
    }
}

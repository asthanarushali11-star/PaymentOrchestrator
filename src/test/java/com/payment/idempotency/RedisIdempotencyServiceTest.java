package com.payment.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.payment.config.IdempotencyProperties;
import com.payment.exception.IdempotencyConflictException;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.response.PaymentResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link RedisIdempotencyService}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisIdempotencyService")
class RedisIdempotencyServiceTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    private RedisIdempotencyService service;
    private IdempotencyProperties props;

    @BeforeEach
    void setUp() {
        props = new IdempotencyProperties();
        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        service = new RedisIdempotencyService(redisTemplate, objectMapper, props);
    }

    @Test
    @DisplayName("acquireLock returns true when Redis SETNX succeeds")
    void shouldReturnTrueWhenLockAcquired() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        boolean result = service.acquireLock("key-123");

        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("acquireLock returns false when lock already held")
    void shouldReturnFalseWhenLockAlreadyHeld() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);

        boolean result = service.acquireLock("key-123");

        assertThat(result).isFalse();
    }

    @Test
    @DisplayName("findExistingRecord returns empty when key not in Redis")
    void shouldReturnEmptyWhenKeyNotFound() {
        when(valueOps.get(props.getKeyPrefix() + "missing-key")).thenReturn(null);

        Optional<IdempotencyRecord> result = service.findExistingRecord("missing-key");

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findExistingRecord deserialises record correctly when found")
    void shouldDeserialiseRecordWhenFound() throws Exception {
        IdempotencyRecord record = IdempotencyRecord.builder()
                .idempotencyKey("key-abc")
                .paymentId("pay-001")
                .status(PaymentStatus.SUCCESS)
                .createdAt(Instant.now())
                .build();

        ObjectMapper om = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String json = om.writeValueAsString(record);

        when(valueOps.get(props.getKeyPrefix() + "key-abc")).thenReturn(json);

        Optional<IdempotencyRecord> result = service.findExistingRecord("key-abc");

        assertThat(result).isPresent();
        assertThat(result.get().getPaymentId()).isEqualTo("pay-001");
        assertThat(result.get().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }

    @Test
    @DisplayName("validateNoConflict throws when fingerprint does not match")
    void shouldThrowOnFingerprintMismatch() throws Exception {
        IdempotencyRecord record = IdempotencyRecord.builder()
                .idempotencyKey("key-xyz")
                .requestFingerprint("original-fingerprint")
                .status(PaymentStatus.SUCCESS)
                .cachedResponse(PaymentResponse.builder().status(PaymentStatus.SUCCESS).build())
                .createdAt(Instant.now())
                .build();

        ObjectMapper om = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String json = om.writeValueAsString(record);

        when(valueOps.get(props.getKeyPrefix() + "key-xyz")).thenReturn(json);

        assertThatThrownBy(() -> service.validateNoConflict("key-xyz", "different-fingerprint"))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    @DisplayName("markCompleted stores PaymentResponse in Redis")
    void shouldStoreResponseOnMarkCompleted() {
        PaymentResponse response = PaymentResponse.builder()
                .paymentId("pay-999")
                .status(PaymentStatus.SUCCESS)
                .amount(new BigDecimal("42.00"))
                .processedBy(ProviderCode.STRIPE)
                .build();

        when(valueOps.get(props.getKeyPrefix() + "key-done")).thenReturn(null);

        service.markCompleted("key-done", response);

        verify(valueOps).set(eq(props.getKeyPrefix() + "key-done"), anyString(), any());
    }
}

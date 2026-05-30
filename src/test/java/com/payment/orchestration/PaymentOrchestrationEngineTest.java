package com.payment.orchestration;

import com.payment.exception.IdempotencyConflictException;
import com.payment.idempotency.IdempotencyRecord;
import com.payment.idempotency.IdempotencyService;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;
import com.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link PaymentOrchestrationEngine}.
 *
 * <p>Verifies idempotency flow branches:
 * <ul>
 *   <li>Lock contention → 409 Conflict</li>
 *   <li>Existing terminal record → cached replay</li>
 *   <li>Payload conflict → 409 Conflict</li>
 *   <li>New payment → delegate to service → mark completed</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentOrchestrationEngine")
class PaymentOrchestrationEngineTest {

    @Mock private PaymentService paymentService;
    @Mock private IdempotencyService idempotencyService;

    @InjectMocks
    private PaymentOrchestrationEngine engine;

    private CreatePaymentRequest validRequest;
    private String idempotencyKey;

    @BeforeEach
    void setUp() {
        idempotencyKey = UUID.randomUUID().toString();
        validRequest = CreatePaymentRequest.builder()
                .merchantId("walmart-us")
                .merchantReference("ORDER-001")
                .amount(new BigDecimal("50.00"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails(CreatePaymentRequest.PaymentDetails.builder()
                        .cardNumber("4111111111111111")
                        .expiryMonth(12)
                        .expiryYear(2027)
                        .cardHolderName("Jane Doe")
                        .build())
                .build();
    }

    @Nested
    @DisplayName("Lock contention scenarios")
    class LockContentionTests {

        @Test
        @DisplayName("should throw IdempotencyConflictException when lock cannot be acquired")
        void shouldThrowWhenLockNotAcquired() {
            when(idempotencyService.acquireLock(idempotencyKey)).thenReturn(false);

            assertThatThrownBy(() -> engine.orchestratePayment(validRequest, idempotencyKey))
                    .isInstanceOf(IdempotencyConflictException.class)
                    .hasMessageContaining("concurrent request");

            verify(paymentService, never()).createPayment(any(), any());
        }
    }

    @Nested
    @DisplayName("Idempotency replay scenarios")
    class IdempotencyReplayTests {

        @Test
        @DisplayName("should return cached response when terminal record exists")
        void shouldReturnCachedResponseForTerminalRecord() {
            PaymentResponse cachedResponse = PaymentResponse.builder()
                    .paymentId("pay-123")
                    .status(PaymentStatus.SUCCESS)
                    .amount(new BigDecimal("50.00"))
                    .currency("USD")
                    .processedBy(ProviderCode.STRIPE)
                    .build();

            IdempotencyRecord existingRecord = IdempotencyRecord.builder()
                    .idempotencyKey(idempotencyKey)
                    .requestFingerprint(computeFingerprint(validRequest))
                    .status(PaymentStatus.SUCCESS)
                    .cachedResponse(cachedResponse)
                    .createdAt(Instant.now())
                    .build();

            when(idempotencyService.acquireLock(idempotencyKey)).thenReturn(true);
            when(idempotencyService.findExistingRecord(idempotencyKey))
                    .thenReturn(Optional.of(existingRecord));

            PaymentResponse result = engine.orchestratePayment(validRequest, idempotencyKey);

            assertThat(result).isNotNull();
            assertThat(result.getPaymentId()).isEqualTo("pay-123");
            assertThat(result.isCachedResponse()).isTrue();
            verify(paymentService, never()).createPayment(any(), any());
            verify(idempotencyService).releaseLock(idempotencyKey);
        }

        @Test
        @DisplayName("should throw conflict when same key used with different payload")
        void shouldThrowConflictOnPayloadMismatch() {
            IdempotencyRecord existingRecord = IdempotencyRecord.builder()
                    .idempotencyKey(idempotencyKey)
                    .requestFingerprint("different_fingerprint_abc123")  // intentionally different
                    .status(PaymentStatus.SUCCESS)
                    .cachedResponse(PaymentResponse.builder().status(PaymentStatus.SUCCESS).build())
                    .build();

            when(idempotencyService.acquireLock(idempotencyKey)).thenReturn(true);
            when(idempotencyService.findExistingRecord(idempotencyKey))
                    .thenReturn(Optional.of(existingRecord));

            assertThatThrownBy(() -> engine.orchestratePayment(validRequest, idempotencyKey))
                    .isInstanceOf(IdempotencyConflictException.class)
                    .hasMessageContaining("different request payload");

            verify(paymentService, never()).createPayment(any(), any());
            verify(idempotencyService).releaseLock(idempotencyKey);
        }
    }

    @Nested
    @DisplayName("New payment processing")
    class NewPaymentTests {

        @Test
        @DisplayName("should create payment and store idempotency record when no existing record")
        void shouldCreatePaymentWhenNoExistingRecord() {
            PaymentResponse serviceResponse = PaymentResponse.builder()
                    .paymentId("pay-456")
                    .status(PaymentStatus.SUCCESS)
                    .amount(validRequest.getAmount())
                    .currency(validRequest.getCurrency())
                    .processedBy(ProviderCode.STRIPE)
                    .build();

            when(idempotencyService.acquireLock(idempotencyKey)).thenReturn(true);
            when(idempotencyService.findExistingRecord(idempotencyKey)).thenReturn(Optional.empty());
            when(paymentService.createPayment(validRequest, idempotencyKey)).thenReturn(serviceResponse);

            PaymentResponse result = engine.orchestratePayment(validRequest, idempotencyKey);

            assertThat(result).isNotNull();
            assertThat(result.getPaymentId()).isEqualTo("pay-456");
            assertThat(result.getStatus()).isEqualTo(PaymentStatus.SUCCESS);

            verify(idempotencyService).saveRecord(any(IdempotencyRecord.class));
            verify(paymentService).createPayment(validRequest, idempotencyKey);
            verify(idempotencyService).markCompleted(eq(idempotencyKey), eq(serviceResponse));
            verify(idempotencyService).releaseLock(idempotencyKey);
        }

        @Test
        @DisplayName("should release lock even when payment service throws exception")
        void shouldReleaseLockOnException() {
            when(idempotencyService.acquireLock(idempotencyKey)).thenReturn(true);
            when(idempotencyService.findExistingRecord(idempotencyKey)).thenReturn(Optional.empty());
            when(paymentService.createPayment(any(), any()))
                    .thenThrow(new RuntimeException("Provider down"));

            assertThatThrownBy(() -> engine.orchestratePayment(validRequest, idempotencyKey))
                    .isInstanceOf(RuntimeException.class);

            // Lock must always be released — even on failure
            verify(idempotencyService).releaseLock(idempotencyKey);
        }
    }

    @Nested
    @DisplayName("Fetch operations")
    class FetchTests {

        @Test
        @DisplayName("fetchPayment delegates to PaymentService")
        void shouldDelegateToPaymentService() {
            PaymentResponse expected = PaymentResponse.builder()
                    .paymentId("pay-789")
                    .status(PaymentStatus.SUCCESS)
                    .build();

            when(paymentService.getPayment("pay-789")).thenReturn(expected);

            PaymentResponse result = engine.fetchPayment("pay-789");

            assertThat(result.getPaymentId()).isEqualTo("pay-789");
            verify(paymentService).getPayment("pay-789");
        }
    }

    // ── Helper: must match engine's computeFingerprint logic ─────────────────
    private String computeFingerprint(CreatePaymentRequest req) {
        String raw = String.join("|",
                req.getMerchantId() != null ? req.getMerchantId() : "",
                req.getMerchantReference() != null ? req.getMerchantReference() : "",
                req.getAmount() != null ? req.getAmount().toPlainString() : "",
                req.getCurrency() != null ? req.getCurrency() : "",
                req.getPaymentMethod() != null ? req.getPaymentMethod().name() : ""
        );
        return Integer.toHexString(raw.hashCode());
    }
}

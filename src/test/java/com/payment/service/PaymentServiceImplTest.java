package com.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.payment.exception.PaymentException;
import com.payment.exception.PaymentNotFoundException;
import com.payment.exception.RoutingException;
import com.payment.idempotency.IdempotencyService;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;
import com.payment.persistence.entity.PaymentEntity;
import com.payment.persistence.repository.PaymentAuditRepository;
import com.payment.persistence.repository.PaymentRepository;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import com.payment.routing.RoutingContext;
import com.payment.retry.RetryExecutor;
import com.payment.routing.RoutingEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link PaymentServiceImpl}.
 *
 * <h3>Positive Scenarios</h3>
 * - createPayment persists entity + returns SUCCESS response
 * - createPayment records audit events
 * - getPayment returns from status cache (cache HIT)
 * - getPayment queries DB on cache MISS and re-caches
 * - getPaymentByMerchantReference finds payment correctly
 *
 * <h3>Negative Scenarios</h3>
 * - getPayment throws PaymentNotFoundException for unknown ID
 * - getPaymentByMerchantReference throws for unknown ref
 * - createPayment propagates PaymentException from RetryExecutor
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentServiceImpl")
class PaymentServiceImplTest {

    @Mock private PaymentRepository         paymentRepository;
    @Mock private PaymentAuditRepository    auditRepository;
    @Mock private RoutingEngine             routingEngine;
    @Mock private RetryExecutor             retryExecutor;
    @Mock private IdempotencyService        idempotencyService;

    @InjectMocks
    private PaymentServiceImpl paymentService;

    private CreatePaymentRequest cardRequest;
    private String idempotencyKey;

    @BeforeEach
    void setUp() {
        // Inject ObjectMapper manually (not a Spring context)
        ObjectMapper om = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        paymentService = new PaymentServiceImpl(
                paymentRepository, auditRepository, routingEngine,
                retryExecutor, idempotencyService, om);

        idempotencyKey = UUID.randomUUID().toString();
        cardRequest = CreatePaymentRequest.builder()
                .merchantId("walmart-us")
                .merchantReference("ORDER-100")
                .amount(new BigDecimal("150.00"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails(CreatePaymentRequest.PaymentDetails.builder()
                        .cardNumber("4111111111111111")
                        .expiryMonth(6)
                        .expiryYear(2028)
                        .cardHolderName("Alice Smith")
                        .build())
                .build();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE — CREATE PAYMENT
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive — createPayment")
    class PositiveCreateTests {

        @Test
        @DisplayName("should save INITIATED entity, route, execute, and return SUCCESS response")
        void shouldCreatePaymentSuccessfully() {
            // Arrange
            List<ProviderCode> providers = List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY);
            ProviderResponse providerResp = ProviderResponse.success(
                    ProviderCode.STRIPE, "stripe_tx_001", "OK", 90L);

            RetryExecutor.ExecutionResult execResult = RetryExecutor.ExecutionResult.success(
                    providerResp, List.of());

            // Stub repository save to return entity with generated fields
            when(paymentRepository.save(any())).thenAnswer(inv -> {
                PaymentEntity e = inv.getArgument(0);
                e.setCreatedAt(Instant.now());
                e.setUpdatedAt(Instant.now());
                return e;
            });
            when(routingEngine.route(any())).thenReturn(providers);
            when(retryExecutor.execute(any(ProviderRequest.class), eq(providers), any()))
                    .thenReturn(execResult);
            // findById called after successful execution to reload entity
            when(paymentRepository.findById(anyString())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                return Optional.of(buildEntity(id, PaymentStatus.INITIATED));
            });

            // Act
            PaymentResponse response = paymentService.createPayment(cardRequest, idempotencyKey);

            // Assert
            assertThat(response).isNotNull();
            assertThat(response.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(response.getProcessedBy()).isEqualTo(ProviderCode.STRIPE);
            assertThat(response.getProviderTransactionId()).isEqualTo("stripe_tx_001");

            // Verify DB interactions
            verify(paymentRepository, times(2)).save(any());     // INITIATED + SUCCESS
            verify(auditRepository, atLeast(2)).save(any());     // at least INITIATED + SUCCESS events
            verify(idempotencyService).cachePaymentStatus(anyString(), eq(response));
        }

        @Test
        @DisplayName("should call routingEngine with correct context derived from request")
        void shouldPassCorrectRoutingContextToEngine() {
            // Arrange
            when(paymentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(routingEngine.route(any())).thenReturn(List.of(ProviderCode.STRIPE));
            when(retryExecutor.execute(any(), any(), any()))
                    .thenReturn(RetryExecutor.ExecutionResult.success(
                            ProviderResponse.success(ProviderCode.STRIPE, "tx1", "OK", 50L), List.of()));
            when(paymentRepository.findById(anyString()))
                    .thenAnswer(inv -> Optional.of(buildEntity(inv.getArgument(0), PaymentStatus.SUCCESS)));

            // Act
            paymentService.createPayment(cardRequest, idempotencyKey);

            // Assert context fields
            var contextCaptor = ArgumentCaptor.forClass(
                    RoutingContext.class);
            verify(routingEngine).route(contextCaptor.capture());
            assertThat(contextCaptor.getValue().getPaymentMethod()).isEqualTo(PaymentMethod.CARD);
            assertThat(contextCaptor.getValue().getAmount()).isEqualByComparingTo("150.00");
            assertThat(contextCaptor.getValue().getCurrency()).isEqualTo("USD");
        }

        @Test
        @DisplayName("should evict status cache on RETRYING state callback")
        void shouldEvictCacheOnRetryingStatus() {
            when(paymentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(routingEngine.route(any())).thenReturn(List.of(ProviderCode.STRIPE));

            // Simulate retryExecutor calling the onStatusChange callback with RETRYING
            when(retryExecutor.execute(any(), any(), any())).thenAnswer(inv -> {
                Consumer<PaymentStatus> callback = inv.getArgument(2);
                callback.accept(PaymentStatus.PROCESSING);
                callback.accept(PaymentStatus.RETRYING);       // triggers cache eviction
                callback.accept(PaymentStatus.PROCESSING);
                return RetryExecutor.ExecutionResult.success(
                        ProviderResponse.success(ProviderCode.STRIPE, "tx2", "OK", 80L), List.of());
            });
            when(paymentRepository.findById(anyString()))
                    .thenAnswer(inv -> Optional.of(buildEntity(inv.getArgument(0), PaymentStatus.SUCCESS)));

            paymentService.createPayment(cardRequest, idempotencyKey);

            verify(idempotencyService, atLeast(1)).evictPaymentStatusCache(anyString());
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE — GET PAYMENT
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive — getPayment")
    class PositiveGetTests {

        @Test
        @DisplayName("should return cached response without hitting DB on cache HIT")
        void shouldReturnCachedResponseOnCacheHit() {
            String paymentId = "pay-cached-123";
            PaymentResponse cached = buildSuccessResponse(paymentId);

            when(idempotencyService.getCachedPaymentStatus(paymentId))
                    .thenReturn(Optional.of(cached));

            PaymentResponse result = paymentService.getPayment(paymentId);

            assertThat(result.getPaymentId()).isEqualTo(paymentId);
            verify(paymentRepository, never()).findById(any());
        }

        @Test
        @DisplayName("should query DB and populate cache on cache MISS")
        void shouldQueryDbAndCacheOnMiss() {
            String paymentId = "pay-db-123";
            PaymentEntity entity = buildEntity(paymentId, PaymentStatus.SUCCESS);
            entity.setCreatedAt(Instant.now());
            entity.setUpdatedAt(Instant.now());

            when(idempotencyService.getCachedPaymentStatus(paymentId)).thenReturn(Optional.empty());
            when(paymentRepository.findById(paymentId)).thenReturn(Optional.of(entity));

            PaymentResponse result = paymentService.getPayment(paymentId);

            assertThat(result.getPaymentId()).isEqualTo(paymentId);
            assertThat(result.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
            verify(idempotencyService).cachePaymentStatus(eq(paymentId), any());
        }

        @Test
        @DisplayName("should find payment by merchant ID and reference")
        void shouldFindByMerchantReference() {
            PaymentEntity entity = buildEntity("pay-merchant-456", PaymentStatus.SUCCESS);
            entity.setMerchantId("walmart-us");
            entity.setMerchantReference("ORDER-XYZ");
            entity.setCreatedAt(Instant.now());
            entity.setUpdatedAt(Instant.now());

            when(paymentRepository.findByMerchantIdAndMerchantReference("walmart-us", "ORDER-XYZ"))
                    .thenReturn(Optional.of(entity));

            PaymentResponse result = paymentService
                    .getPaymentByMerchantReference("walmart-us", "ORDER-XYZ");

            assertThat(result.getMerchantReference()).isEqualTo("ORDER-XYZ");
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative — Error Scenarios")
    class NegativeTests {

        @Test
        @DisplayName("getPayment throws PaymentNotFoundException for unknown paymentId")
        void shouldThrowNotFoundForUnknownId() {
            when(idempotencyService.getCachedPaymentStatus("ghost-id")).thenReturn(Optional.empty());
            when(paymentRepository.findById("ghost-id")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> paymentService.getPayment("ghost-id"))
                    .isInstanceOf(PaymentNotFoundException.class)
                    .hasMessageContaining("ghost-id");
        }

        @Test
        @DisplayName("getPaymentByMerchantReference throws PaymentNotFoundException when not found")
        void shouldThrowNotFoundForUnknownMerchantRef() {
            when(paymentRepository.findByMerchantIdAndMerchantReference("m1", "REF-MISSING"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> paymentService
                    .getPaymentByMerchantReference("m1", "REF-MISSING"))
                    .isInstanceOf(PaymentNotFoundException.class);
        }

        @Test
        @DisplayName("createPayment propagates PaymentException thrown by RetryExecutor")
        void shouldPropagateExceptionFromRetryExecutor() {
            when(paymentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(routingEngine.route(any())).thenReturn(List.of(ProviderCode.STRIPE));
            when(retryExecutor.execute(any(), any(), any()))
                    .thenThrow(new PaymentException(
                            "ALL_PROVIDERS_FAILED",
                            "All retries exhausted",
                            org.springframework.http.HttpStatus.BAD_GATEWAY));

            assertThatThrownBy(() -> paymentService.createPayment(cardRequest, idempotencyKey))
                    .isInstanceOf(PaymentException.class)
                    .hasMessageContaining("All retries exhausted");
        }

        @Test
        @DisplayName("createPayment propagates RoutingException when no providers available")
        void shouldPropagateRoutingException() {
            when(paymentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(routingEngine.route(any()))
                    .thenThrow(new RoutingException(PaymentMethod.CARD));

            assertThatThrownBy(() -> paymentService.createPayment(cardRequest, idempotencyKey))
                    .isInstanceOf(RoutingException.class);
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private PaymentEntity buildEntity(String paymentId, PaymentStatus status) {
        return PaymentEntity.builder()
                .paymentId(paymentId)
                .merchantId("walmart-us")
                .merchantReference("ORDER-100")
                .idempotencyKey(idempotencyKey)
                .amount(new BigDecimal("150.00"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .status(status)
                .processedBy(PaymentStatus.SUCCESS.equals(status) ? ProviderCode.STRIPE : null)
                .providerTransactionId(PaymentStatus.SUCCESS.equals(status) ? "stripe_tx_001" : null)
                .statusMessage("OK")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }

    private PaymentResponse buildSuccessResponse(String paymentId) {
        return PaymentResponse.builder()
                .paymentId(paymentId)
                .status(PaymentStatus.SUCCESS)
                .amount(new BigDecimal("150.00"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .processedBy(ProviderCode.STRIPE)
                .createdAt(Instant.now())
                .build();
    }
}

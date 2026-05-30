package com.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payment.exception.PaymentNotFoundException;
import com.payment.idempotency.IdempotencyService;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;
import com.payment.persistence.entity.PaymentAuditEntity;
import com.payment.persistence.entity.PaymentEntity;
import com.payment.persistence.repository.PaymentAuditRepository;
import com.payment.persistence.repository.PaymentRepository;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import com.payment.retry.RetryExecutor;
import com.payment.routing.RoutingContext;
import com.payment.routing.RoutingEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Primary implementation of {@link PaymentService}.
 *
 * <h3>createPayment Flow</h3>
 * <pre>
 *  1. Generate paymentId (UUID)
 *  2. Persist PaymentEntity with status INITIATED
 *  3. Record INITIATED audit event
 *  4. Build RoutingContext → invoke RoutingEngine → get ordered provider list
 *  5. Build ProviderRequest
 *  6. Execute with RetryExecutor (handles retry/failover + status callbacks)
 *  7. Update entity to SUCCESS / FAILED
 *  8. Record terminal audit event
 *  9. Update Redis status cache
 * 10. Return PaymentResponse
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentAuditRepository auditRepository;
    private final RoutingEngine routingEngine;
    private final RetryExecutor retryExecutor;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;

    // ── Create Payment ────────────────────────────────────────────────────────

    @Override
    @Transactional
    public PaymentResponse createPayment(CreatePaymentRequest request, String idempotencyKey) {
        String paymentId = UUID.randomUUID().toString();
        log.info("[PaymentService] Creating payment paymentId={}, merchantRef={}, method={}",
                paymentId, request.getMerchantReference(), request.getPaymentMethod());

        // ── Step 1: Persist INITIATED record ─────────────────────────────────
        PaymentEntity entity = PaymentEntity.builder()
                .paymentId(paymentId)
                .merchantId(request.getMerchantId())
                .merchantReference(request.getMerchantReference())
                .idempotencyKey(idempotencyKey)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .paymentMethod(request.getPaymentMethod())
                .status(PaymentStatus.INITIATED)
                .statusMessage("Payment initiated")
                .build();

        entity = paymentRepository.save(entity);
        recordAudit(entity, null, PaymentStatus.INITIATED, null, "Payment created and queued for processing", 0);

        // ── Step 2: Route ─────────────────────────────────────────────────────
        RoutingContext routingContext = buildRoutingContext(request);
        List<ProviderCode> orderedProviders = routingEngine.route(routingContext);
        log.info("[PaymentService] Routing selected providers: {}", orderedProviders);

        // ── Step 3: Build provider request ────────────────────────────────────
        ProviderRequest providerRequest = ProviderRequest.from(paymentId, idempotencyKey, request);

        // ── Step 4: Execute with retry/failover ───────────────────────────────
        final PaymentEntity finalEntity = entity;
        int[] attemptCounter = {0};

        RetryExecutor.ExecutionResult result = retryExecutor.execute(
                providerRequest,
                orderedProviders,
                newStatus -> {
                    attemptCounter[0]++;
                    updateEntityStatus(finalEntity.getPaymentId(), newStatus,
                            "Processing with attempt " + attemptCounter[0]);
                    if (PaymentStatus.RETRYING.equals(newStatus)) {
                        recordAudit(finalEntity, PaymentStatus.PROCESSING, PaymentStatus.RETRYING,
                                null, "Transient error — retrying", attemptCounter[0]);
                    }
                }
        );

        // ── Step 5: Persist terminal state ────────────────────────────────────
        ProviderResponse providerResponse = result.providerResponse();
        entity = paymentRepository.findById(paymentId).orElseThrow();
        entity.setStatus(PaymentStatus.SUCCESS);
        entity.setProcessedBy(providerResponse.getProvider());
        entity.setProviderTransactionId(providerResponse.getProviderTransactionId());
        entity.setStatusMessage("Payment successful via " + providerResponse.getProvider());
        entity.setAttemptLog(serialiseAttempts(result.attempts()));
        entity.setUpdatedAt(Instant.now());
        entity = paymentRepository.save(entity);

        recordAudit(entity, PaymentStatus.PROCESSING, PaymentStatus.SUCCESS,
                providerResponse.getProvider(),
                "Payment approved by " + providerResponse.getProvider() +
                " [txId=" + providerResponse.getProviderTransactionId() + "]",
                attemptCounter[0]);

        // ── Step 6: Build and cache response ──────────────────────────────────
        PaymentResponse response = buildResponse(entity, result.attempts(), idempotencyKey, false);
        idempotencyService.cachePaymentStatus(paymentId, response);

        log.info("[PaymentService] Payment SUCCESS paymentId={}, provider={}, txId={}",
                paymentId, providerResponse.getProvider(), providerResponse.getProviderTransactionId());

        return response;
    }

    // ── Get Payment ───────────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public PaymentResponse getPayment(String paymentId) {
        // Try cache first (short-circuit DB for hot reads)
        Optional<PaymentResponse> cached = idempotencyService.getCachedPaymentStatus(paymentId);
        if (cached.isPresent()) {
            log.debug("[PaymentService] Cache HIT for paymentId={}", paymentId);
            return cached.get();
        }

        log.debug("[PaymentService] Cache MISS for paymentId={} — querying DB", paymentId);
        PaymentEntity entity = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));

        PaymentResponse response = buildResponse(entity, List.of(), null, false);
        idempotencyService.cachePaymentStatus(paymentId, response);
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentResponse getPaymentByMerchantReference(String merchantId, String merchantReference) {
        PaymentEntity entity = paymentRepository
                .findByMerchantIdAndMerchantReference(merchantId, merchantReference)
                .orElseThrow(() -> new PaymentNotFoundException(
                        "merchantId=" + merchantId + ", ref=" + merchantReference));
        return buildResponse(entity, List.of(), null, false);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private RoutingContext buildRoutingContext(CreatePaymentRequest request) {
        ProviderCode preferred = null;
        if (request.getPreferredProvider() != null) {
            try {
                preferred = ProviderCode.valueOf(request.getPreferredProvider().toUpperCase());
            } catch (IllegalArgumentException e) {
                log.warn("[PaymentService] Unknown preferredProvider '{}' — ignoring",
                        request.getPreferredProvider());
            }
        }

        return RoutingContext.builder()
                .paymentMethod(request.getPaymentMethod())
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .merchantId(request.getMerchantId())
                .preferredProvider(preferred)
                .metadata(request.getMetadata())
                .build();
    }

    private void updateEntityStatus(String paymentId, PaymentStatus status, String message) {
        paymentRepository.updateStatus(paymentId, status, message, Instant.now());
        idempotencyService.evictPaymentStatusCache(paymentId);
    }

    private void recordAudit(PaymentEntity entity,
                              PaymentStatus fromStatus,
                              PaymentStatus toStatus,
                              ProviderCode provider,
                              String description,
                              int attemptNumber) {
        PaymentAuditEntity audit = PaymentAuditEntity.builder()
                .payment(entity)
                .fromStatus(fromStatus)
                .toStatus(toStatus)
                .provider(provider)
                .eventDescription(description)
                .attemptNumber(attemptNumber > 0 ? attemptNumber : null)
                .build();
        auditRepository.save(audit);
    }

    private PaymentResponse buildResponse(PaymentEntity entity,
                                          List<PaymentResponse.ProviderAttempt> attempts,
                                          String idempotencyKey,
                                          boolean cached) {
        return PaymentResponse.builder()
                .paymentId(entity.getPaymentId())
                .merchantReference(entity.getMerchantReference())
                .status(entity.getStatus())
                .amount(entity.getAmount())
                .currency(entity.getCurrency())
                .paymentMethod(entity.getPaymentMethod())
                .processedBy(entity.getProcessedBy())
                .providerTransactionId(entity.getProviderTransactionId())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .message(entity.getStatusMessage())
                .idempotencyKey(idempotencyKey)
                .cachedResponse(cached)
                .providerAttempts(attempts.isEmpty() ? null : attempts)
                .build();
    }

    private String serialiseAttempts(List<PaymentResponse.ProviderAttempt> attempts) {
        try {
            return objectMapper.writeValueAsString(attempts);
        } catch (JsonProcessingException e) {
            log.warn("[PaymentService] Failed to serialise attempt log", e);
            return "[]";
        }
    }
}

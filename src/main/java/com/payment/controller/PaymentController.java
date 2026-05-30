package com.payment.controller;

import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.ApiResponse;
import com.payment.model.response.PaymentResponse;
import com.payment.orchestration.PaymentOrchestrationEngine;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * REST controller for the Payment Orchestration API.
 *
 * <h3>API Endpoints</h3>
 * <pre>
 *   POST   /api/v1/payments                                  — Create payment
 *   GET    /api/v1/payments/{paymentId}                       — Fetch by payment ID
 *   GET    /api/v1/payments/merchant/{merchantId}/{reference} — Fetch by merchant reference
 * </pre>
 *
 * <h3>Idempotency</h3>
 * Every {@code POST /payments} call MUST include the {@code Idempotency-Key} header.
 * The value should be a client-generated UUID (v4). Submitting the same key + payload
 * multiple times is safe and returns the same response. Submitting the same key with a
 * different payload returns {@code 409 Conflict}.
 *
 * <h3>Example cURL</h3>
 * <pre>
 * curl -X POST http://localhost:8080/api/v1/payments \
 *   -H "Content-Type: application/json" \
 *   -H "Idempotency-Key: a1b2c3d4-e5f6-7890-abcd-ef1234567890" \
 *   -d '{
 *     "merchantId": "walmart-us",
 *     "merchantReference": "ORDER-12345",
 *     "amount": 99.99,
 *     "currency": "USD",
 *     "paymentMethod": "CARD",
 *     "paymentDetails": {
 *       "cardNumber": "4111111111111111",
 *       "expiryMonth": 12,
 *       "expiryYear": 2027,
 *       "cardHolderName": "John Doe"
 *     },
 *     "customer": {
 *       "name": "John Doe",
 *       "email": "john.doe@example.com",
 *       "phone": "+14155551234"
 *     }
 *   }'
 * </pre>
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final PaymentOrchestrationEngine orchestrationEngine;

    // ── Create Payment ────────────────────────────────────────────────────────

    /**
     * Creates (and immediately processes) a new payment.
     *
     * <p>This endpoint is idempotent: re-submitting with the same
     * {@code Idempotency-Key} and identical payload returns the original response
     * with {@code cachedResponse: true}.
     *
     * @param idempotencyKey required header — client-generated UUID
     * @param request        payment details
     * @return {@code 201 Created} with the payment response
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<PaymentResponse>> createPayment(
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) @NotBlank String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {

        log.info("[PaymentController] POST /api/v1/payments idempotencyKey={}, merchantRef={}",
                idempotencyKey, request.getMerchantReference());

        PaymentResponse response = orchestrationEngine.orchestratePayment(request, idempotencyKey);

        // Return 200 OK for replayed (cached) responses; 201 for freshly processed payments
        HttpStatus status = response.isCachedResponse() ? HttpStatus.OK : HttpStatus.CREATED;

        return ResponseEntity.status(status).body(ApiResponse.ok(response));
    }

    // ── Fetch Payment by ID ───────────────────────────────────────────────────

    /**
     * Retrieves the current state of a payment by its internal ID.
     *
     * @param paymentId orchestrator-assigned UUID
     * @return {@code 200 OK} with the payment response
     */
    @GetMapping(
            value = "/{paymentId}",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<PaymentResponse>> getPayment(
            @PathVariable @NotBlank String paymentId) {

        log.info("[PaymentController] GET /api/v1/payments/{}", paymentId);

        PaymentResponse response = orchestrationEngine.fetchPayment(paymentId);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    // ── Fetch Payment by Merchant Reference ───────────────────────────────────

    /**
     * Retrieves a payment using the merchant's own order/reference ID.
     * Useful when the caller does not have the internal {@code paymentId}.
     *
     * @param merchantId  merchant identifier
     * @param reference   merchant's order reference
     * @return {@code 200 OK} with the payment response
     */
    @GetMapping(
            value = "/merchant/{merchantId}/{reference}",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<PaymentResponse>> getPaymentByMerchantReference(
            @PathVariable @NotBlank String merchantId,
            @PathVariable @NotBlank String reference) {

        log.info("[PaymentController] GET /api/v1/payments/merchant/{}/{}", merchantId, reference);

        PaymentResponse response = orchestrationEngine.fetchByMerchantReference(merchantId, reference);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

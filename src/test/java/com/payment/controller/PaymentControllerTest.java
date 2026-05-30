package com.payment.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payment.exception.IdempotencyConflictException;
import com.payment.exception.PaymentNotFoundException;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;
import com.payment.orchestration.PaymentOrchestrationEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Web-layer tests for {@link PaymentController}.
 *
 * <p>Uses {@code @WebMvcTest} to load only the web layer — the orchestration engine
 * is mocked so we can focus purely on HTTP concerns:
 * request mapping, validation, serialisation, and status codes.
 *
 * <h3>Positive Scenarios</h3>
 * - Create CARD payment → 201 Created
 * - Create UPI payment → 201 Created
 * - Idempotent replay (same key, same payload) → 200 OK + cachedResponse=true
 * - Fetch payment by ID → 200 OK
 * - Fetch payment by merchant reference → 200 OK
 *
 * <h3>Negative Scenarios</h3>
 * - Missing Idempotency-Key header → 400 Bad Request
 * - Request body missing required fields → 400 Bad Request
 * - Invalid amount (zero / negative) → 400 Bad Request
 * - Invalid currency format → 400 Bad Request
 * - Invalid UPI VPA format → 400 Bad Request
 * - Payment not found → 404 Not Found
 * - Idempotency key conflict → 409 Conflict
 * - Concurrent duplicate in-flight → 409 Conflict
 * - Malformed JSON body → 400 Bad Request
 */
@WebMvcTest(PaymentController.class)
@DisplayName("PaymentController")
class PaymentControllerTest {

    private static final String BASE_URL       = "/api/v1/payments";
    private static final String IDEM_KEY_HDR   = "Idempotency-Key";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private PaymentOrchestrationEngine orchestrationEngine;
    @MockBean private JpaMetamodelMappingContext  jpaMetamodelMappingContext;

    private String idempotencyKey;
    private PaymentResponse successResponse;

    @BeforeEach
    void setUp() {
        idempotencyKey = UUID.randomUUID().toString();
        successResponse = PaymentResponse.builder()
                .paymentId("pay-" + UUID.randomUUID())
                .merchantReference("ORDER-001")
                .status(PaymentStatus.SUCCESS)
                .amount(new BigDecimal("99.99"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .processedBy(ProviderCode.STRIPE)
                .providerTransactionId("stripe_abc123")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .idempotencyKey(idempotencyKey)
                .cachedResponse(false)
                .build();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive — Create Payment")
    class PositiveCreateTests {

        @Test
        @DisplayName("POST /payments with valid CARD request returns 201 Created")
        void createCardPayment_returns201() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenReturn(successResponse);

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andDo(print())
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.processedBy").value("STRIPE"))
                    .andExpect(jsonPath("$.data.amount").value(99.99))
                    .andExpect(jsonPath("$.data.currency").value("USD"))
                    .andExpect(jsonPath("$.data.cachedResponse").value(false));
        }

        @Test
        @DisplayName("POST /payments with valid UPI request returns 201 Created")
        void createUpiPayment_returns201() throws Exception {
            PaymentResponse upiResponse = successResponse.toBuilder()
                    .paymentMethod(PaymentMethod.UPI)
                    .processedBy(ProviderCode.GOOGLE_PAY)
                    .providerTransactionId("GPAY_TXN123")
                    .build();

            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenReturn(upiResponse);

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validUpiRequest())))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.paymentMethod").value("UPI"))
                    .andExpect(jsonPath("$.data.processedBy").value("GOOGLE_PAY"));
        }

        @Test
        @DisplayName("POST /payments with same idempotency key returns 200 OK (idempotent replay)")
        void idempotentReplay_returns200() throws Exception {
            PaymentResponse cachedResponse = successResponse.toBuilder()
                    .cachedResponse(true)
                    .build();

            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenReturn(cachedResponse);

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isOk())                       // 200 — not 201 — for replay
                    .andExpect(jsonPath("$.data.cachedResponse").value(true))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"));
        }

        @Test
        @DisplayName("POST /payments with optional preferredProvider field is accepted")
        void createPaymentWithPreferredProvider_returns201() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .preferredProvider("RAZORPAY")
                    .build();

            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenReturn(successResponse);

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("POST /payments response contains providerAttempts when present")
        void createPayment_responseContainsProviderAttempts() throws Exception {
            PaymentResponse withAttempts = successResponse.toBuilder()
                    .providerAttempts(List.of(
                            PaymentResponse.ProviderAttempt.builder()
                                    .provider(ProviderCode.STRIPE)
                                    .attemptNumber(1)
                                    .outcome(PaymentStatus.SUCCESS)
                                    .durationMs(120L)
                                    .build()))
                    .build();

            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenReturn(withAttempts);

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.providerAttempts", hasSize(1)))
                    .andExpect(jsonPath("$.data.providerAttempts[0].provider").value("STRIPE"))
                    .andExpect(jsonPath("$.data.providerAttempts[0].outcome").value("SUCCESS"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE — FETCH SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive — Fetch Payment")
    class PositiveFetchTests {

        @Test
        @DisplayName("GET /payments/{paymentId} returns 200 OK with payment details")
        void fetchByPaymentId_returns200() throws Exception {
            String paymentId = successResponse.getPaymentId();
            when(orchestrationEngine.fetchPayment(paymentId)).thenReturn(successResponse);

            mockMvc.perform(get(BASE_URL + "/" + paymentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.paymentId").value(paymentId))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.amount").value(99.99));
        }

        @Test
        @DisplayName("GET /payments/merchant/{id}/{ref} returns 200 OK")
        void fetchByMerchantRef_returns200() throws Exception {
            when(orchestrationEngine.fetchByMerchantReference("walmart-us", "ORDER-001"))
                    .thenReturn(successResponse);

            mockMvc.perform(get(BASE_URL + "/merchant/walmart-us/ORDER-001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.merchantReference").value("ORDER-001"));
        }

        @Test
        @DisplayName("GET /payments/{paymentId} response has correct JSON envelope structure")
        void fetchResponse_hasCorrectEnvelopeStructure() throws Exception {
            String paymentId = successResponse.getPaymentId();
            when(orchestrationEngine.fetchPayment(paymentId)).thenReturn(successResponse);

            mockMvc.perform(get(BASE_URL + "/" + paymentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").exists())
                    .andExpect(jsonPath("$.data").exists())
                    .andExpect(jsonPath("$.timestamp").exists())
                    .andExpect(jsonPath("$.error").doesNotExist());   // null fields are excluded
        }

        @Test
        @DisplayName("GET /payments/{paymentId} for FAILED payment returns status FAILED")
        void fetchFailedPayment_returnsFailedStatus() throws Exception {
            PaymentResponse failedResponse = successResponse.toBuilder()
                    .status(PaymentStatus.FAILED)
                    .processedBy(null)
                    .message("All providers exhausted")
                    .build();
            String paymentId = failedResponse.getPaymentId();

            when(orchestrationEngine.fetchPayment(paymentId)).thenReturn(failedResponse);

            mockMvc.perform(get(BASE_URL + "/" + paymentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("FAILED"))
                    .andExpect(jsonPath("$.data.message").value("All providers exhausted"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE — VALIDATION SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative — Request Validation")
    class NegativeValidationTests {

        @Test
        @DisplayName("POST /payments without Idempotency-Key header returns 400")
        void missingIdempotencyKeyHeader_returns400() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("MISSING_HEADER"))
                    .andExpect(jsonPath("$.error.message").value(containsString("Idempotency-Key")));
        }

        @Test
        @DisplayName("POST /payments with missing merchantId returns 400")
        void missingMerchantId_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder().merchantId(null).build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("merchantId"))));
        }

        @Test
        @DisplayName("POST /payments with missing merchantReference returns 400")
        void missingMerchantReference_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder().merchantReference(null).build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("merchantReference"))));
        }

        @Test
        @DisplayName("POST /payments with zero amount returns 400")
        void zeroAmount_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .amount(BigDecimal.ZERO).build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("amount"))));
        }

        @Test
        @DisplayName("POST /payments with negative amount returns 400")
        void negativeAmount_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .amount(new BigDecimal("-10.00")).build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        @Test
        @DisplayName("POST /payments with invalid currency (lowercase) returns 400")
        void lowercaseCurrency_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .currency("usd").build();   // must be uppercase ISO-4217

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("currency"))));
        }

        @Test
        @DisplayName("POST /payments with 4-letter currency returns 400")
        void invalidCurrencyLength_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .currency("USDD").build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        @Test
        @DisplayName("POST /payments with missing paymentMethod returns 400")
        void missingPaymentMethod_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .paymentMethod(null).build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("paymentMethod"))));
        }

        @Test
        @DisplayName("POST /payments with invalid UPI VPA format returns 400")
        void invalidUpiVpa_returns400() throws Exception {
            CreatePaymentRequest req = validUpiRequest().toBuilder()
                    .paymentDetails(CreatePaymentRequest.PaymentDetails.builder()
                            .upiVpa("not-a-valid-vpa-no-at-sign")
                            .build())
                    .build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        @Test
        @DisplayName("POST /payments with invalid customer email returns 400")
        void invalidCustomerEmail_returns400() throws Exception {
            CreatePaymentRequest req = validCardRequest().toBuilder()
                    .customer(CreatePaymentRequest.CustomerInfo.builder()
                            .name("John Doe")
                            .email("not-an-email")
                            .build())
                    .build();

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasItem(containsString("email"))));
        }

        @Test
        @DisplayName("POST /payments with malformed JSON returns 400")
        void malformedJson_returns400() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{ this is not valid json }"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST_BODY"));
        }

        @Test
        @DisplayName("POST /payments with empty body returns 400")
        void emptyBody_returns400() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE — DOMAIN / BUSINESS ERROR SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative — Domain Errors")
    class NegativeDomainTests {

        @Test
        @DisplayName("GET /payments/{id} for unknown paymentId returns 404")
        void fetchUnknownPayment_returns404() throws Exception {
            when(orchestrationEngine.fetchPayment("nonexistent-id"))
                    .thenThrow(new PaymentNotFoundException("nonexistent-id"));

            mockMvc.perform(get(BASE_URL + "/nonexistent-id"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_FOUND"))
                    .andExpect(jsonPath("$.error.message").value(containsString("nonexistent-id")));
        }

        @Test
        @DisplayName("GET /payments/merchant/{id}/{ref} for unknown ref returns 404")
        void fetchUnknownMerchantRef_returns404() throws Exception {
            when(orchestrationEngine.fetchByMerchantReference("walmart-us", "UNKNOWN"))
                    .thenThrow(new PaymentNotFoundException("merchantId=walmart-us, ref=UNKNOWN"));

            mockMvc.perform(get(BASE_URL + "/merchant/walmart-us/UNKNOWN"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_FOUND"));
        }

        @Test
        @DisplayName("POST /payments with conflicting idempotency key returns 409")
        void idempotencyConflict_returns409() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenThrow(new IdempotencyConflictException(idempotencyKey,
                            "Request payload does not match the original request"));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"))
                    .andExpect(jsonPath("$.error.message").value(containsString(idempotencyKey)));
        }

        @Test
        @DisplayName("POST /payments with concurrent duplicate in-flight returns 409")
        void concurrentDuplicate_returns409() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenThrow(new IdempotencyConflictException(idempotencyKey,
                            "A concurrent request with this idempotency key is already being processed"));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"));
        }

        @Test
        @DisplayName("POST /payments when all providers fail returns 502")
        void allProvidersFail_returns502() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenThrow(new com.payment.exception.PaymentException(
                            "ALL_PROVIDERS_FAILED",
                            "All providers exhausted after 6 attempts",
                            org.springframework.http.HttpStatus.BAD_GATEWAY));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.error.code").value("ALL_PROVIDERS_FAILED"));
        }

        @Test
        @DisplayName("POST /payments when no providers available for method returns 422")
        void noProviderForMethod_returns422() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(idempotencyKey)))
                    .thenThrow(new com.payment.exception.RoutingException(PaymentMethod.CARD));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCardRequest())))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.error.code").value("NO_PROVIDER_AVAILABLE"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════════════

    private CreatePaymentRequest validCardRequest() {
        return CreatePaymentRequest.builder()
                .merchantId("walmart-us")
                .merchantReference("ORDER-001")
                .amount(new BigDecimal("99.99"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails(CreatePaymentRequest.PaymentDetails.builder()
                        .cardNumber("4111111111111111")
                        .expiryMonth(12)
                        .expiryYear(2027)
                        .cardHolderName("Jane Doe")
                        .build())
                .customer(CreatePaymentRequest.CustomerInfo.builder()
                        .name("Jane Doe")
                        .email("jane@example.com")
                        .phone("+14155551234")
                        .build())
                .build();
    }

    private CreatePaymentRequest validUpiRequest() {
        return CreatePaymentRequest.builder()
                .merchantId("walmart-in")
                .merchantReference("ORDER-002")
                .amount(new BigDecimal("500.00"))
                .currency("INR")
                .paymentMethod(PaymentMethod.UPI)
                .paymentDetails(CreatePaymentRequest.PaymentDetails.builder()
                        .upiVpa("customer@okicici")
                        .build())
                .build();
    }
}

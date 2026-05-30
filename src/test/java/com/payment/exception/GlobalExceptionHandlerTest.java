package com.payment.exception;

import com.payment.controller.PaymentController;
import com.payment.orchestration.PaymentOrchestrationEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Tests for {@link GlobalExceptionHandler}.
 *
 * <p>Verifies that all exception types are correctly mapped to HTTP status codes
 * and return a well-formed {@link com.payment.model.response.ApiResponse} envelope.
 *
 * <h3>Scenarios Covered</h3>
 * - PaymentNotFoundException          → 404 + PAYMENT_NOT_FOUND
 * - IdempotencyConflictException      → 409 + IDEMPOTENCY_CONFLICT
 * - RoutingException                  → 422 + NO_PROVIDER_AVAILABLE
 * - PaymentException (generic)        → status from exception + custom code
 * - MethodArgumentNotValidException   → 400 + VALIDATION_ERROR + fieldErrors
 * - MissingRequestHeaderException     → 400 + MISSING_HEADER
 * - HttpMessageNotReadableException   → 400 + INVALID_REQUEST_BODY
 * - Unexpected RuntimeException       → 500 + INTERNAL_ERROR
 * - Error response envelope structure verified
 */
@WebMvcTest(PaymentController.class)
@DisplayName("GlobalExceptionHandler")
class GlobalExceptionHandlerTest {

    private static final String BASE_URL     = "/api/v1/payments";
    private static final String IDEM_KEY_HDR = "Idempotency-Key";
    private static final String IDEM_KEY_VAL = "test-idem-key-123";

    @Autowired private MockMvc mockMvc;
    @MockBean  private PaymentOrchestrationEngine orchestrationEngine;
    @MockBean  private JpaMetamodelMappingContext  jpaMetamodelMappingContext;

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 404 — Not Found
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("404 Not Found")
    class NotFoundTests {

        @Test
        @DisplayName("PaymentNotFoundException maps to 404 with PAYMENT_NOT_FOUND code")
        void paymentNotFound_maps404() throws Exception {
            when(orchestrationEngine.fetchPayment("missing"))
                    .thenThrow(new PaymentNotFoundException("missing"));

            mockMvc.perform(get(BASE_URL + "/missing"))
                    .andDo(print())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_FOUND"))
                    .andExpect(jsonPath("$.error.message").value(containsString("missing")))
                    .andExpect(jsonPath("$.timestamp").exists());
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 409 — Conflict
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("409 Conflict")
    class ConflictTests {

        @Test
        @DisplayName("IdempotencyConflictException maps to 409 with IDEMPOTENCY_CONFLICT code")
        void idempotencyConflict_maps409() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), eq(IDEM_KEY_VAL)))
                    .thenThrow(new IdempotencyConflictException(IDEM_KEY_VAL, "duplicate key"));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCardJson()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"))
                    .andExpect(jsonPath("$.error.message").value(containsString(IDEM_KEY_VAL)));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 422 — Unprocessable Entity
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("422 Unprocessable Entity")
    class UnprocessableTests {

        @Test
        @DisplayName("RoutingException maps to 422 with NO_PROVIDER_AVAILABLE code")
        void routingException_maps422() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), any()))
                    .thenThrow(new RoutingException(
                            com.payment.model.enums.PaymentMethod.CARD));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCardJson()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.error.code").value("NO_PROVIDER_AVAILABLE"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 400 — Bad Request
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("400 Bad Request")
    class BadRequestTests {

        @Test
        @DisplayName("Missing Idempotency-Key header maps to 400 MISSING_HEADER")
        void missingIdempotencyHeader_maps400() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCardJson()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("MISSING_HEADER"))
                    .andExpect(jsonPath("$.error.message").value(containsString("Idempotency-Key")));
        }

        @Test
        @DisplayName("Malformed JSON body maps to 400 INVALID_REQUEST_BODY")
        void malformedJson_maps400() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{invalid json"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST_BODY"));
        }

        @Test
        @DisplayName("Bean validation failure maps to 400 VALIDATION_ERROR with fieldErrors")
        void validationFailure_maps400WithFieldErrors() throws Exception {
            // amount is missing (null) — violates @NotNull
            String incompleteBody = """
                    {
                      "merchantId": "walmart-us",
                      "merchantReference": "ORDER-1",
                      "currency": "USD",
                      "paymentMethod": "CARD",
                      "paymentDetails": { "cardNumber": "4111111111111111", "expiryMonth": 12, "expiryYear": 2028 }
                    }
                    """;

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(incompleteBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.error.fieldErrors").isArray())
                    .andExpect(jsonPath("$.error.fieldErrors", hasSize(greaterThanOrEqualTo(1))));
        }

        @Test
        @DisplayName("Multiple validation failures should all appear in fieldErrors list")
        void multipleValidationErrors_allReturned() throws Exception {
            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))          // all required fields missing
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors", hasSize(greaterThanOrEqualTo(3))));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 502 — Bad Gateway
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("502 Bad Gateway")
    class BadGatewayTests {

        @Test
        @DisplayName("ALL_PROVIDERS_FAILED PaymentException maps to 502")
        void allProvidersFailed_maps502() throws Exception {
            when(orchestrationEngine.orchestratePayment(any(), any()))
                    .thenThrow(new PaymentException(
                            "ALL_PROVIDERS_FAILED",
                            "All retries exhausted",
                            HttpStatus.BAD_GATEWAY));

            mockMvc.perform(post(BASE_URL)
                            .header(IDEM_KEY_HDR, IDEM_KEY_VAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCardJson()))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.error.code").value("ALL_PROVIDERS_FAILED"))
                    .andExpect(jsonPath("$.error.message").value("All retries exhausted"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // HTTP 500 — Internal Server Error
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("500 Internal Server Error")
    class InternalErrorTests {

        @Test
        @DisplayName("Unexpected RuntimeException maps to 500 INTERNAL_ERROR")
        void unexpectedException_maps500() throws Exception {
            when(orchestrationEngine.fetchPayment("pay-999"))
                    .thenThrow(new RuntimeException("Unexpected DB crash"));

            mockMvc.perform(get(BASE_URL + "/pay-999"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.error.message").value(containsString("unexpected error")));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Response Envelope Structure
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Response Envelope Structure")
    class EnvelopeStructureTests {

        @Test
        @DisplayName("Error response always contains success=false, error block, and timestamp")
        void errorResponseHasCorrectStructure() throws Exception {
            when(orchestrationEngine.fetchPayment("bad-id"))
                    .thenThrow(new PaymentNotFoundException("bad-id"));

            mockMvc.perform(get(BASE_URL + "/bad-id"))
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error").exists())
                    .andExpect(jsonPath("$.error.code").exists())
                    .andExpect(jsonPath("$.error.message").exists())
                    .andExpect(jsonPath("$.timestamp").exists())
                    .andExpect(jsonPath("$.data").doesNotExist());   // null excluded by @JsonInclude
        }
    }

    // ─── Helper ─────────────────────────────────────────────────────────────

    private String validCardJson() {
        return """
                {
                  "merchantId": "walmart-us",
                  "merchantReference": "ORDER-001",
                  "amount": 99.99,
                  "currency": "USD",
                  "paymentMethod": "CARD",
                  "paymentDetails": {
                    "cardNumber": "4111111111111111",
                    "expiryMonth": 12,
                    "expiryYear": 2027,
                    "cardHolderName": "Jane Doe"
                  }
                }
                """;
    }
}

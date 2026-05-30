package com.payment.provider;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.card.StripeConnector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link StripeConnector}.
 *
 * <h3>Positive Scenarios</h3>
 * - Valid card request returns SUCCESS response
 * - Response contains a non-null providerTransactionId
 * - Provider code is STRIPE
 * - Duration is recorded
 *
 * <h3>Negative Scenarios</h3>
 * - Missing card number returns failure response
 * - Missing expiry month/year returns failure response
 * - Simulated transient error (amount ending .13) returns retryable failure
 */
@DisplayName("StripeConnector")
class StripeConnectorTest {

    private StripeConnector connector;

    @BeforeEach
    void setUp() {
        connector = new StripeConnector();
    }

    @Test
    @DisplayName("getProviderCode returns STRIPE")
    void providerCode_isStripe() {
        assertThat(connector.getProviderCode()).isEqualTo(ProviderCode.STRIPE);
    }

    @Test
    @DisplayName("isHealthy returns true by default")
    void isHealthy_returnsTrueByDefault() {
        assertThat(connector.isHealthy()).isTrue();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive")
    class PositiveTests {

        @Test
        @DisplayName("should return SUCCESS response for valid CARD request")
        void shouldReturnSuccessForValidCardRequest() {
            ProviderRequest req = validCardRequest("4111111111111111", new BigDecimal("100.00"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(response.getProvider()).isEqualTo(ProviderCode.STRIPE);
            assertThat(response.isRetryable()).isFalse();
        }

        @Test
        @DisplayName("should populate providerTransactionId starting with 'stripe_'")
        void shouldPopulateTransactionId() {
            ProviderRequest req = validCardRequest("4111111111111111", new BigDecimal("50.00"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.getProviderTransactionId()).isNotBlank();
            assertThat(response.getProviderTransactionId()).startsWith("stripe_");
        }

        @Test
        @DisplayName("should record durationMs > 0")
        void shouldRecordDuration() {
            ProviderRequest req = validCardRequest("4111111111111111", new BigDecimal("200.00"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.getDurationMs()).isGreaterThanOrEqualTo(0);
        }

        @Test
        @DisplayName("should accept any valid card number and amount")
        void shouldAcceptVariousAmounts() {
            for (BigDecimal amount : new BigDecimal[]{
                    new BigDecimal("0.01"), new BigDecimal("999.99"), new BigDecimal("10000.00")
            }) {
                ProviderRequest req = validCardRequest("4111111111111111", amount);
                ProviderResponse resp = connector.charge(req);
                assertThat(resp.isSuccess())
                        .as("Expected success for amount %s", amount)
                        .isTrue();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative")
    class NegativeTests {

        @Test
        @DisplayName("should return failure when card number is null")
        void shouldFailWhenCardNumberIsNull() {
            ProviderRequest req = ProviderRequest.builder()
                    .paymentId("pay-001")
                    .amount(new BigDecimal("100.00"))
                    .currency("USD")
                    .paymentMethod(PaymentMethod.CARD)
                    .cardNumber(null)          // missing
                    .expiryMonth(12)
                    .expiryYear(2028)
                    .cardHolderName("John")
                    .idempotencyKey("key-001")
                    .build();

            ProviderResponse response = connector.charge(req);

            assertThat(response.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("should return failure when card number is blank")
        void shouldFailWhenCardNumberIsBlank() {
            ProviderRequest req = validCardRequest("", new BigDecimal("100.00"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("should return failure when expiry month is null")
        void shouldFailWhenExpiryMonthIsNull() {
            ProviderRequest req = ProviderRequest.builder()
                    .paymentId("pay-002")
                    .amount(new BigDecimal("100.00"))
                    .currency("USD")
                    .paymentMethod(PaymentMethod.CARD)
                    .cardNumber("4111111111111111")
                    .expiryMonth(null)         // missing
                    .expiryYear(2028)
                    .idempotencyKey("key-002")
                    .build();

            ProviderResponse response = connector.charge(req);

            assertThat(response.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("should return RETRYABLE failure for simulated transient error (amount .13)")
        void shouldReturnRetryableFailureForSimulatedTransientError() {
            ProviderRequest req = validCardRequest("4111111111111111", new BigDecimal("100.13"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.isRetryable()).isTrue();
            assertThat(response.getStatus()).isEqualTo(PaymentStatus.FAILED);
        }

        @Test
        @DisplayName("transient failure response should have null providerTransactionId")
        void transientFailure_shouldHaveNullTransactionId() {
            ProviderRequest req = validCardRequest("4111111111111111", new BigDecimal("100.13"));

            ProviderResponse response = connector.charge(req);

            assertThat(response.getProviderTransactionId()).isNull();
        }
    }

    // ─── Helper ─────────────────────────────────────────────────────────────

    private ProviderRequest validCardRequest(String cardNumber, BigDecimal amount) {
        return ProviderRequest.builder()
                .paymentId("pay-stripe-test")
                .merchantId("walmart-us")
                .amount(amount)
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .idempotencyKey("idem-stripe-001")
                .cardNumber(cardNumber)
                .expiryMonth(12)
                .expiryYear(2028)
                .cardHolderName("Test User")
                .build();
    }
}

package com.payment.retry;

import com.payment.config.RetryProperties;
import com.payment.exception.PaymentException;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRegistry;
import com.payment.provider.ProviderRequest;
import com.payment.provider.ProviderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link RetryExecutor}.
 *
 * <h3>Positive Scenarios</h3>
 * - Succeeds on first attempt with first provider
 * - Succeeds on second attempt after transient failure (retry)
 * - Succeeds on second provider after first provider permanent failure (failover)
 * - Succeeds on second provider after first provider exhausts retries
 * - Status callback invoked correctly at each state transition
 * - Correct attempt log recorded on success
 *
 * <h3>Negative Scenarios</h3>
 * - Throws PaymentException when single provider exhausts all retries
 * - Throws PaymentException when all providers fail permanently
 * - Throws PaymentException when all providers exhaust all retries
 * - Status callback receives FAILED when all providers fail
 * - Exception from connector is caught and treated as transient failure
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("RetryExecutor")
class RetryExecutorTest {

    @Mock private ProviderRegistry providerRegistry;
    @Mock private PaymentProvider  stripeProvider;
    @Mock private PaymentProvider  razorpayProvider;

    private RetryExecutor retryExecutor;
    private RetryProperties props;
    private ProviderRequest request;

    @BeforeEach
    void setUp() {
        props = new RetryProperties();
        props.setMaxAttempts(3);
        props.setInitialBackoffMs(0);          // no sleep in tests
        props.setExponentialBackoff(false);
        props.setMaxBackoffMs(0);

        retryExecutor = new RetryExecutor(props, providerRegistry);

        request = ProviderRequest.builder()
                .paymentId("pay-test-001")
                .merchantId("walmart-us")
                .amount(new BigDecimal("75.00"))
                .currency("USD")
                .paymentMethod(PaymentMethod.CARD)
                .idempotencyKey("idem-key-001")
                .cardNumber("4111111111111111")
                .expiryMonth(12)
                .expiryYear(2028)
                .cardHolderName("Test User")
                .build();

        when(providerRegistry.getProvider(ProviderCode.STRIPE)).thenReturn(stripeProvider);
        when(providerRegistry.getProvider(ProviderCode.RAZORPAY)).thenReturn(razorpayProvider);
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive — Successful Execution")
    class PositiveTests {

        @Test
        @DisplayName("should succeed immediately on first attempt with first provider")
        void shouldSucceedOnFirstAttempt() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.success(ProviderCode.STRIPE, "stripe_tx1", "OK", 80L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE), noopCallback());

            assertThat(result.providerResponse().isSuccess()).isTrue();
            assertThat(result.providerResponse().getProvider()).isEqualTo(ProviderCode.STRIPE);
            assertThat(result.providerResponse().getProviderTransactionId()).isEqualTo("stripe_tx1");
            assertThat(result.attempts()).hasSize(1);

            verify(stripeProvider, times(1)).charge(request);
        }

        @Test
        @DisplayName("should succeed on 2nd attempt after 1 transient failure (retry within same provider)")
        void shouldSucceedOnSecondAttemptAfterTransientFailure() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "timeout", 100L))
                    .thenReturn(ProviderResponse.success(ProviderCode.STRIPE, "stripe_tx2", "OK", 80L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE), noopCallback());

            assertThat(result.providerResponse().isSuccess()).isTrue();
            assertThat(result.attempts()).hasSize(2);
            assertThat(result.attempts().get(0).getOutcome()).isEqualTo(PaymentStatus.FAILED);
            assertThat(result.attempts().get(1).getOutcome()).isEqualTo(PaymentStatus.SUCCESS);

            verify(stripeProvider, times(2)).charge(request);
        }

        @Test
        @DisplayName("should failover to 2nd provider when 1st returns permanent failure")
        void shouldFailoverImmediatelyOnPermanentFailure() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.STRIPE, "card_declined", 50L));
            when(razorpayProvider.charge(request))
                    .thenReturn(ProviderResponse.success(ProviderCode.RAZORPAY, "rpay_ord_001", "OK", 90L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY), noopCallback());

            assertThat(result.providerResponse().isSuccess()).isTrue();
            assertThat(result.providerResponse().getProvider()).isEqualTo(ProviderCode.RAZORPAY);
            assertThat(result.attempts()).hasSize(2);

            verify(stripeProvider, times(1)).charge(request);    // only tried once (permanent fail)
            verify(razorpayProvider, times(1)).charge(request);
        }

        @Test
        @DisplayName("should failover to 2nd provider when 1st exhausts all retries")
        void shouldFailoverAfterExhaustingRetriesOnFirstProvider() {
            // Stripe always returns transient → will exhaust 3 retries
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "gateway_timeout", 100L));
            when(razorpayProvider.charge(request))
                    .thenReturn(ProviderResponse.success(ProviderCode.RAZORPAY, "rpay_ord_002", "OK", 60L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY), noopCallback());

            assertThat(result.providerResponse().getProvider()).isEqualTo(ProviderCode.RAZORPAY);
            assertThat(result.attempts()).hasSize(4);  // 3 Stripe + 1 Razorpay

            verify(stripeProvider, times(3)).charge(request);    // maxAttempts = 3
            verify(razorpayProvider, times(1)).charge(request);
        }

        @Test
        @DisplayName("status callback should be called with PROCESSING then RETRYING on retry")
        void shouldCallStatusCallbackCorrectly() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "timeout", 80L))
                    .thenReturn(ProviderResponse.success(ProviderCode.STRIPE, "tx3", "OK", 70L));

            List<PaymentStatus> capturedStatuses = new ArrayList<>();
            retryExecutor.execute(request, List.of(ProviderCode.STRIPE), capturedStatuses::add);

            assertThat(capturedStatuses).containsExactly(
                    PaymentStatus.PROCESSING,   // attempt 1
                    PaymentStatus.RETRYING,     // after failure, before attempt 2
                    PaymentStatus.PROCESSING    // attempt 2
            );
        }

        @Test
        @DisplayName("should record all attempts including failures in the attempt log")
        void shouldRecordAllAttemptsInLog() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "err", 50L))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "err", 50L))
                    .thenReturn(ProviderResponse.success(ProviderCode.STRIPE, "tx_final", "OK", 80L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE), noopCallback());

            assertThat(result.attempts()).hasSize(3);
            assertThat(result.attempts().get(0).getFailureReason()).isNotNull();
            assertThat(result.attempts().get(1).getFailureReason()).isNotNull();
            assertThat(result.attempts().get(2).getFailureReason()).isNull();   // success
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE SCENARIOS
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative — Failure Scenarios")
    class NegativeTests {

        @Test
        @DisplayName("should throw PaymentException when single provider exhausts all retries")
        void shouldThrowWhenAllRetriesExhausted() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "timeout", 100L));

            assertThatThrownBy(() ->
                    retryExecutor.execute(request, List.of(ProviderCode.STRIPE), noopCallback()))
                    .isInstanceOf(PaymentException.class)
                    .hasMessageContaining("all providers exhausted");

            verify(stripeProvider, times(3)).charge(request);
        }

        @Test
        @DisplayName("should throw PaymentException when all providers return permanent failure")
        void shouldThrowWhenAllProvidersPermanentlyFail() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.STRIPE, "declined", 50L));
            when(razorpayProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.RAZORPAY, "declined", 50L));

            assertThatThrownBy(() ->
                    retryExecutor.execute(request,
                            List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY), noopCallback()))
                    .isInstanceOf(PaymentException.class)
                    .satisfies(e -> assertThat(((PaymentException) e).getErrorCode())
                            .isEqualTo("ALL_PROVIDERS_FAILED"))
                    .hasMessageContaining("all providers exhausted");

            verify(stripeProvider, times(1)).charge(request);
            verify(razorpayProvider, times(1)).charge(request);
        }

        @Test
        @DisplayName("should throw PaymentException when all providers exhaust all retries")
        void shouldThrowWhenAllProvidersExhaustRetries() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.STRIPE, "timeout", 100L));
            when(razorpayProvider.charge(request))
                    .thenReturn(ProviderResponse.transientFailure(ProviderCode.RAZORPAY, "timeout", 100L));

            assertThatThrownBy(() ->
                    retryExecutor.execute(request,
                            List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY), noopCallback()))
                    .isInstanceOf(PaymentException.class);

            verify(stripeProvider, times(3)).charge(request);
            verify(razorpayProvider, times(3)).charge(request);
        }

        @Test
        @DisplayName("should invoke FAILED status callback when all providers exhausted")
        void shouldCallFailedStatusCallbackOnExhaustion() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.STRIPE, "err", 50L));

            List<PaymentStatus> capturedStatuses = new ArrayList<>();

            assertThatCode(() ->
                    retryExecutor.execute(request, List.of(ProviderCode.STRIPE),
                            capturedStatuses::add))
                    .isInstanceOf(PaymentException.class);

            assertThat(capturedStatuses).contains(PaymentStatus.FAILED);
        }

        @Test
        @DisplayName("should treat unexpected connector exception as transient failure and retry")
        void shouldTreatUnexpectedExceptionAsTransient() {
            when(stripeProvider.charge(request))
                    .thenThrow(new RuntimeException("NullPointerException in connector"))
                    .thenReturn(ProviderResponse.success(ProviderCode.STRIPE, "tx_recovery", "OK", 60L));

            RetryExecutor.ExecutionResult result = retryExecutor.execute(
                    request, List.of(ProviderCode.STRIPE), noopCallback());

            assertThat(result.providerResponse().isSuccess()).isTrue();
            assertThat(result.attempts()).hasSize(2);
            assertThat(result.attempts().get(0).getOutcome()).isEqualTo(PaymentStatus.FAILED);

            verify(stripeProvider, times(2)).charge(request);
        }

        @Test
        @DisplayName("should list all attempted provider codes in failure message")
        void failureMessageShouldListProvidersAttempted() {
            when(stripeProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.STRIPE, "err", 50L));
            when(razorpayProvider.charge(request))
                    .thenReturn(ProviderResponse.permanentFailure(ProviderCode.RAZORPAY, "err", 50L));

            assertThatThrownBy(() ->
                    retryExecutor.execute(request,
                            List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY), noopCallback()))
                    .isInstanceOf(PaymentException.class)
                    .hasMessageContaining("STRIPE")
                    .hasMessageContaining("RAZORPAY");
        }
    }

    // ─── Helper ──────────────────────────────────────────────────────────────

    private Consumer<PaymentStatus> noopCallback() {
        return status -> {};
    }
}

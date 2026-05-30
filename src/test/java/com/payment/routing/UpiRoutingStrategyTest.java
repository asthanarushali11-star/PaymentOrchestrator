package com.payment.routing;

import com.payment.config.RoutingProperties;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRegistry;
import com.payment.routing.strategy.UpiRoutingStrategy;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link UpiRoutingStrategy}.
 *
 * <h3>Positive Scenarios</h3>
 * - Returns providers in configured order
 * - VPA handle @okicici routes to GOOGLE_PAY first
 * - VPA handle @ybl routes to PHONE_PE first
 * - VPA handle @razorpay routes to RAZORPAY first
 * - Unknown VPA handle falls back to configured order
 * - Honours preferred provider by moving it to front
 * - Preferred provider + VPA handle: preferred wins
 *
 * <h3>Negative Scenarios</h3>
 * - Excludes unhealthy providers
 * - Returns empty list when all providers are unhealthy
 * - Preferred provider unhealthy is ignored (stays in original order)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("UpiRoutingStrategy")
class UpiRoutingStrategyTest {

    @Mock private ProviderRegistry providerRegistry;

    private RoutingProperties routingProperties;
    private UpiRoutingStrategy strategy;

    @BeforeEach
    void setUp() {
        routingProperties = new RoutingProperties();
        RoutingProperties.MethodConfig upiConfig = new RoutingProperties.MethodConfig();
        upiConfig.setProviders(List.of(
                ProviderCode.GOOGLE_PAY,
                ProviderCode.PHONE_PE,
                ProviderCode.RAZORPAY));
        routingProperties.setUpi(upiConfig);

        strategy = new UpiRoutingStrategy(routingProperties, providerRegistry);

        // Default: all healthy
        mockHealth(ProviderCode.GOOGLE_PAY, true);
        mockHealth(ProviderCode.PHONE_PE,   true);
        mockHealth(ProviderCode.RAZORPAY,   true);
    }

    @Test
    @DisplayName("should support UPI payment method")
    void shouldSupportUpiMethod() {
        assertThat(strategy.getSupportedMethod()).isEqualTo(PaymentMethod.UPI);
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive")
    class PositiveTests {

        @Test
        @DisplayName("should return providers in configured order when no VPA hint")
        void shouldReturnDefaultOrderWithoutVpa() {
            RoutingContext context = baseContext(null);
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result).containsExactly(
                    ProviderCode.GOOGLE_PAY, ProviderCode.PHONE_PE, ProviderCode.RAZORPAY);
        }

        @Test
        @DisplayName("should route @okicici VPA handle to GOOGLE_PAY first")
        void shouldRouteOkicicHandleToGooglePay() {
            RoutingContext context = baseContext("customer@okicici");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.GOOGLE_PAY);
        }

        @Test
        @DisplayName("should route @oksbi VPA handle to GOOGLE_PAY first")
        void shouldRouteOksbiHandleToGooglePay() {
            RoutingContext context = baseContext("user@oksbi");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.GOOGLE_PAY);
        }

        @Test
        @DisplayName("should route @ybl VPA handle to PHONE_PE first")
        void shouldRouteYblHandleToPhonePe() {
            RoutingContext context = baseContext("user@ybl");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.PHONE_PE);
        }

        @Test
        @DisplayName("should route @ibl VPA handle to PHONE_PE first")
        void shouldRouteIblHandleToPhonePe() {
            RoutingContext context = baseContext("user@ibl");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.PHONE_PE);
        }

        @Test
        @DisplayName("should route @razorpay VPA handle to RAZORPAY first")
        void shouldRouteRazorpayHandleToRazorpay() {
            RoutingContext context = baseContext("merchant@razorpay");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.RAZORPAY);
        }

        @Test
        @DisplayName("should fall back to configured order for unknown VPA handle")
        void shouldFallbackForUnknownHandle() {
            RoutingContext context = baseContext("user@unknownbank");
            List<ProviderCode> result = strategy.selectProviders(context);
            assertThat(result.get(0)).isEqualTo(ProviderCode.GOOGLE_PAY);  // default first
        }

        @Test
        @DisplayName("should honour explicit preferred provider and move it to front")
        void shouldHonourPreferredProvider() {
            RoutingContext context = RoutingContext.builder()
                    .paymentMethod(PaymentMethod.UPI)
                    .amount(new BigDecimal("500.00"))
                    .currency("INR")
                    .preferredProvider(ProviderCode.RAZORPAY)
                    .build();

            List<ProviderCode> result = strategy.selectProviders(context);

            assertThat(result.get(0)).isEqualTo(ProviderCode.RAZORPAY);
            assertThat(result).contains(ProviderCode.GOOGLE_PAY, ProviderCode.PHONE_PE);
        }

        @Test
        @DisplayName("should return all 3 healthy providers")
        void shouldReturnAllHealthyProviders() {
            RoutingContext context = baseContext(null);
            assertThat(strategy.selectProviders(context)).hasSize(3);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative")
    class NegativeTests {

        @Test
        @DisplayName("should exclude unhealthy GOOGLE_PAY from result")
        void shouldExcludeUnhealthyGooglePay() {
            mockHealth(ProviderCode.GOOGLE_PAY, false);

            List<ProviderCode> result = strategy.selectProviders(baseContext(null));

            assertThat(result).doesNotContain(ProviderCode.GOOGLE_PAY);
            assertThat(result).containsExactlyInAnyOrder(ProviderCode.PHONE_PE, ProviderCode.RAZORPAY);
        }

        @Test
        @DisplayName("should return empty list when all UPI providers are unhealthy")
        void shouldReturnEmptyWhenAllUnhealthy() {
            mockHealth(ProviderCode.GOOGLE_PAY, false);
            mockHealth(ProviderCode.PHONE_PE,   false);
            mockHealth(ProviderCode.RAZORPAY,   false);

            List<ProviderCode> result = strategy.selectProviders(baseContext(null));

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("should ignore unhealthy preferred provider — not moved to front")
        void shouldIgnoreUnhealthyPreferredProvider() {
            mockHealth(ProviderCode.PHONE_PE, false);

            RoutingContext context = RoutingContext.builder()
                    .paymentMethod(PaymentMethod.UPI)
                    .amount(new BigDecimal("200.00"))
                    .currency("INR")
                    .preferredProvider(ProviderCode.PHONE_PE)   // unhealthy
                    .build();

            List<ProviderCode> result = strategy.selectProviders(context);

            assertThat(result).doesNotContain(ProviderCode.PHONE_PE);
            assertThat(result.get(0)).isNotEqualTo(ProviderCode.PHONE_PE);
        }

        @Test
        @DisplayName("should skip VPA-based routing when VPA not in metadata")
        void shouldSkipVpaRoutingWhenMetadataAbsent() {
            // No metadata — should fall back to configured order
            RoutingContext context = RoutingContext.builder()
                    .paymentMethod(PaymentMethod.UPI)
                    .amount(new BigDecimal("100.00"))
                    .currency("INR")
                    .build();

            List<ProviderCode> result = strategy.selectProviders(context);

            assertThat(result.get(0)).isEqualTo(ProviderCode.GOOGLE_PAY);  // configured default
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private RoutingContext baseContext(String vpa) {
        RoutingContext.RoutingContextBuilder builder = RoutingContext.builder()
                .paymentMethod(PaymentMethod.UPI)
                .amount(new BigDecimal("500.00"))
                .currency("INR");
        if (vpa != null) {
            builder.metadata(Map.of("upiVpa", vpa));
        }
        return builder.build();
    }

    private void mockHealth(ProviderCode code, boolean healthy) {
        PaymentProvider p = mock(PaymentProvider.class);
        when(p.isHealthy()).thenReturn(healthy);
        when(providerRegistry.findProvider(code)).thenReturn(Optional.of(p));
    }
}

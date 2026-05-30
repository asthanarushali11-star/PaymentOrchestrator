package com.payment.provider;

import com.payment.model.enums.ProviderCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ProviderRegistry}.
 *
 * <h3>Positive Scenarios</h3>
 * - getProvider returns correct connector by code
 * - findProvider returns Optional.of(connector) when registered
 * - getAllProviders returns immutable map with all connectors
 * - Registry auto-indexes all injected providers at construction
 *
 * <h3>Negative Scenarios</h3>
 * - getProvider throws IllegalArgumentException for unregistered code
 * - findProvider returns Optional.empty() for unregistered code
 */
@DisplayName("ProviderRegistry")
class ProviderRegistryTest {

    private PaymentProvider stripeConnector;
    private PaymentProvider razorpayConnector;
    private PaymentProvider googlePayConnector;
    private ProviderRegistry registry;

    @BeforeEach
    void setUp() {
        stripeConnector    = mockProvider(ProviderCode.STRIPE);
        razorpayConnector  = mockProvider(ProviderCode.RAZORPAY);
        googlePayConnector = mockProvider(ProviderCode.GOOGLE_PAY);

        registry = new ProviderRegistry(
                List.of(stripeConnector, razorpayConnector, googlePayConnector));
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive")
    class PositiveTests {

        @Test
        @DisplayName("getProvider returns STRIPE connector for STRIPE code")
        void shouldReturnStripeConnector() {
            PaymentProvider result = registry.getProvider(ProviderCode.STRIPE);
            assertThat(result).isSameAs(stripeConnector);
        }

        @Test
        @DisplayName("getProvider returns RAZORPAY connector for RAZORPAY code")
        void shouldReturnRazorpayConnector() {
            assertThat(registry.getProvider(ProviderCode.RAZORPAY)).isSameAs(razorpayConnector);
        }

        @Test
        @DisplayName("getProvider returns GOOGLE_PAY connector for GOOGLE_PAY code")
        void shouldReturnGooglePayConnector() {
            assertThat(registry.getProvider(ProviderCode.GOOGLE_PAY)).isSameAs(googlePayConnector);
        }

        @Test
        @DisplayName("findProvider returns Optional.of for registered code")
        void findProvider_returnsOptionalOf() {
            Optional<PaymentProvider> result = registry.findProvider(ProviderCode.STRIPE);
            assertThat(result).isPresent().contains(stripeConnector);
        }

        @Test
        @DisplayName("getAllProviders returns map with all 3 registered connectors")
        void getAllProviders_returnsAllConnectors() {
            assertThat(registry.getAllProviders())
                    .hasSize(3)
                    .containsKeys(ProviderCode.STRIPE, ProviderCode.RAZORPAY, ProviderCode.GOOGLE_PAY);
        }

        @Test
        @DisplayName("getAllProviders returns unmodifiable map")
        void getAllProviders_returnsUnmodifiableMap() {
            var map = registry.getAllProviders();
            assertThatThrownBy(() -> map.put(ProviderCode.PHONE_PE, mock(PaymentProvider.class)))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative")
    class NegativeTests {

        @Test
        @DisplayName("getProvider throws IllegalArgumentException for unregistered PHONE_PE")
        void shouldThrowForUnregisteredProvider() {
            assertThatThrownBy(() -> registry.getProvider(ProviderCode.PHONE_PE))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("PHONE_PE");
        }

        @Test
        @DisplayName("findProvider returns Optional.empty for unregistered code")
        void findProvider_returnsEmptyForUnregistered() {
            Optional<PaymentProvider> result = registry.findProvider(ProviderCode.PHONE_PE);
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("registry with empty provider list should have no entries")
        void emptyRegistryHasNoEntries() {
            ProviderRegistry emptyRegistry = new ProviderRegistry(List.of());
            assertThat(emptyRegistry.getAllProviders()).isEmpty();
        }
    }

    // ─── Helper ──────────────────────────────────────────────────────────────

    private PaymentProvider mockProvider(ProviderCode code) {
        PaymentProvider p = mock(PaymentProvider.class);
        when(p.getProviderCode()).thenReturn(code);
        return p;
    }
}

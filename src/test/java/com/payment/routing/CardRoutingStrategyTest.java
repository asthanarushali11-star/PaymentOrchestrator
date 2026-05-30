package com.payment.routing;

import com.payment.config.RoutingProperties;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRegistry;
import com.payment.routing.strategy.CardRoutingStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link CardRoutingStrategy}.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("CardRoutingStrategy")
class CardRoutingStrategyTest {

    @Mock private ProviderRegistry providerRegistry;

    private RoutingProperties routingProperties;
    private CardRoutingStrategy strategy;

    @BeforeEach
    void setUp() {
        routingProperties = new RoutingProperties();
        RoutingProperties.MethodConfig cardConfig = new RoutingProperties.MethodConfig();
        cardConfig.setProviders(List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY));
        routingProperties.setCard(cardConfig);

        strategy = new CardRoutingStrategy(routingProperties, providerRegistry);

        // Default: all providers healthy
        mockProviderHealth(ProviderCode.STRIPE, true);
        mockProviderHealth(ProviderCode.RAZORPAY, true);
    }

    @Test
    @DisplayName("should support CARD payment method")
    void shouldSupportCardMethod() {
        assertThat(strategy.getSupportedMethod()).isEqualTo(PaymentMethod.CARD);
    }

    @Test
    @DisplayName("should return providers in configured order by default")
    void shouldReturnProvidersInConfiguredOrder() {
        RoutingContext context = RoutingContext.builder()
                .paymentMethod(PaymentMethod.CARD)
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();

        List<ProviderCode> result = strategy.selectProviders(context);

        assertThat(result).containsExactly(ProviderCode.STRIPE, ProviderCode.RAZORPAY);
    }

    @Test
    @DisplayName("should prioritise STRIPE for high-value USD transactions")
    void shouldPrioritiseStripeForHighValue() {
        // By default STRIPE is first anyway, but set RAZORPAY first to verify re-ordering
        RoutingProperties.MethodConfig cardConfig = new RoutingProperties.MethodConfig();
        cardConfig.setProviders(List.of(ProviderCode.RAZORPAY, ProviderCode.STRIPE));
        routingProperties.setCard(cardConfig);

        RoutingContext context = RoutingContext.builder()
                .paymentMethod(PaymentMethod.CARD)
                .amount(new BigDecimal("15000.00"))
                .currency("USD")
                .build();

        List<ProviderCode> result = strategy.selectProviders(context);

        assertThat(result.get(0)).isEqualTo(ProviderCode.STRIPE);
    }

    @Test
    @DisplayName("should honour preferred provider when healthy")
    void shouldHonourPreferredProvider() {
        RoutingContext context = RoutingContext.builder()
                .paymentMethod(PaymentMethod.CARD)
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .preferredProvider(ProviderCode.RAZORPAY)
                .build();

        List<ProviderCode> result = strategy.selectProviders(context);

        assertThat(result.get(0)).isEqualTo(ProviderCode.RAZORPAY);
        assertThat(result).contains(ProviderCode.STRIPE);
    }

    @Test
    @DisplayName("should exclude unhealthy providers from result")
    void shouldExcludeUnhealthyProviders() {
        mockProviderHealth(ProviderCode.STRIPE, false);

        RoutingContext context = RoutingContext.builder()
                .paymentMethod(PaymentMethod.CARD)
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();

        List<ProviderCode> result = strategy.selectProviders(context);

        assertThat(result).doesNotContain(ProviderCode.STRIPE);
        assertThat(result).containsExactly(ProviderCode.RAZORPAY);
    }

    // ── Helper ────────────────────────────────────────────────────────────────

    private void mockProviderHealth(ProviderCode code, boolean healthy) {
        PaymentProvider mockProvider = mock(PaymentProvider.class);
        when(mockProvider.isHealthy()).thenReturn(healthy);
        when(providerRegistry.findProvider(code)).thenReturn(Optional.of(mockProvider));
    }
}

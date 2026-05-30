package com.payment.routing;

import com.payment.exception.RoutingException;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.routing.factory.RoutingStrategyFactory;
import com.payment.routing.strategy.RoutingStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link RoutingEngine}.
 *
 * <h3>Positive Scenarios</h3>
 * - Routes CARD to correct provider list
 * - Routes UPI to correct provider list
 * - Returns ordered provider list from strategy
 *
 * <h3>Negative Scenarios</h3>
 * - Throws RoutingException for unsupported payment method
 * - Throws RoutingException when strategy returns empty list
 * - Throws RoutingException when strategy returns null
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RoutingEngine")
class RoutingEngineTest {

    @Mock private RoutingStrategyFactory strategyFactory;
    @Mock private RoutingStrategy        mockStrategy;

    @InjectMocks
    private RoutingEngine routingEngine;

    private RoutingContext cardContext;
    private RoutingContext upiContext;

    @BeforeEach
    void setUp() {
        cardContext = RoutingContext.builder()
                .paymentMethod(PaymentMethod.CARD)
                .amount(new BigDecimal("200.00"))
                .currency("USD")
                .merchantId("walmart-us")
                .build();

        upiContext = RoutingContext.builder()
                .paymentMethod(PaymentMethod.UPI)
                .amount(new BigDecimal("1000.00"))
                .currency("INR")
                .merchantId("walmart-in")
                .build();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // POSITIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("✅ Positive")
    class PositiveTests {

        @Test
        @DisplayName("should delegate to strategy factory and return provider list for CARD")
        void shouldReturnProviderListForCard() {
            when(strategyFactory.getStrategy(PaymentMethod.CARD)).thenReturn(mockStrategy);
            when(mockStrategy.selectProviders(cardContext))
                    .thenReturn(List.of(ProviderCode.STRIPE, ProviderCode.RAZORPAY));

            List<ProviderCode> result = routingEngine.route(cardContext);

            assertThat(result).containsExactly(ProviderCode.STRIPE, ProviderCode.RAZORPAY);
            verify(strategyFactory).getStrategy(PaymentMethod.CARD);
        }

        @Test
        @DisplayName("should delegate to strategy factory and return provider list for UPI")
        void shouldReturnProviderListForUpi() {
            when(strategyFactory.getStrategy(PaymentMethod.UPI)).thenReturn(mockStrategy);
            when(mockStrategy.selectProviders(upiContext))
                    .thenReturn(List.of(ProviderCode.GOOGLE_PAY, ProviderCode.PHONE_PE));

            List<ProviderCode> result = routingEngine.route(upiContext);

            assertThat(result).containsExactly(ProviderCode.GOOGLE_PAY, ProviderCode.PHONE_PE);
            verify(strategyFactory).getStrategy(PaymentMethod.UPI);
        }

        @Test
        @DisplayName("should return single-provider list when strategy returns only one provider")
        void shouldReturnSingleProviderList() {
            when(strategyFactory.getStrategy(PaymentMethod.CARD)).thenReturn(mockStrategy);
            when(mockStrategy.selectProviders(cardContext)).thenReturn(List.of(ProviderCode.STRIPE));

            List<ProviderCode> result = routingEngine.route(cardContext);

            assertThat(result).hasSize(1).containsExactly(ProviderCode.STRIPE);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NEGATIVE
    // ═══════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("❌ Negative")
    class NegativeTests {

        @Test
        @DisplayName("should propagate RoutingException from factory for unsupported method")
        void shouldThrowWhenFactoryReturnsNoStrategy() {
            when(strategyFactory.getStrategy(PaymentMethod.WALLET))
                    .thenThrow(new RoutingException(PaymentMethod.WALLET));

            RoutingContext walletContext = RoutingContext.builder()
                    .paymentMethod(PaymentMethod.WALLET)
                    .amount(BigDecimal.TEN)
                    .currency("USD")
                    .build();

            assertThatThrownBy(() -> routingEngine.route(walletContext))
                    .isInstanceOf(RoutingException.class)
                    .hasMessageContaining("WALLET");
        }

        @Test
        @DisplayName("should throw RoutingException when strategy returns empty provider list")
        void shouldThrowWhenStrategyReturnsEmptyList() {
            when(strategyFactory.getStrategy(PaymentMethod.CARD)).thenReturn(mockStrategy);
            when(mockStrategy.selectProviders(cardContext)).thenReturn(Collections.emptyList());

            assertThatThrownBy(() -> routingEngine.route(cardContext))
                    .isInstanceOf(RoutingException.class);
        }

        @Test
        @DisplayName("should throw RoutingException when strategy returns null")
        void shouldThrowWhenStrategyReturnsNull() {
            when(strategyFactory.getStrategy(PaymentMethod.CARD)).thenReturn(mockStrategy);
            when(mockStrategy.selectProviders(cardContext)).thenReturn(null);

            assertThatThrownBy(() -> routingEngine.route(cardContext))
                    .isInstanceOf(RoutingException.class);
        }
    }
}

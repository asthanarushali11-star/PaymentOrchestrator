package com.payment.routing.strategy;

import com.payment.config.RoutingProperties;
import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.provider.PaymentProvider;
import com.payment.provider.ProviderRegistry;
import com.payment.routing.RoutingContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Routing strategy for {@link PaymentMethod#CARD} payments.
 *
 * <h3>Routing Logic</h3>
 * <ol>
 *   <li>If the client specified a {@code preferredProvider} that supports CARD and is healthy,
 *       put it first in the list.</li>
 *   <li>Then add remaining healthy CARD-supporting providers in the priority order
 *       defined in {@code payment.routing.card.providers} config.</li>
 *   <li>Large-amount transactions (>= 10,000 USD) are routed to Stripe first for
 *       higher authorisation rates — demonstrating context-aware routing.</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CardRoutingStrategy implements RoutingStrategy {

    private static final BigDecimal HIGH_VALUE_THRESHOLD = new BigDecimal("10000");

    private final RoutingProperties routingProperties;
    private final ProviderRegistry providerRegistry;

    @Override
    public PaymentMethod getSupportedMethod() {
        return PaymentMethod.CARD;
    }

    @Override
    public List<ProviderCode> selectProviders(RoutingContext context) {
        List<ProviderCode> configuredProviders = routingProperties.getCard().getProviders();

        // Filter to healthy providers only
        List<ProviderCode> healthyProviders = configuredProviders.stream()
                .filter(code -> isHealthy(code))
                .collect(Collectors.toCollection(ArrayList::new));

        log.debug("[CardRoutingStrategy] Healthy CARD providers: {}", healthyProviders);

        // Apply high-value routing override: put STRIPE first if above threshold
        if (isHighValue(context) && healthyProviders.contains(ProviderCode.STRIPE)) {
            healthyProviders.remove(ProviderCode.STRIPE);
            healthyProviders.add(0, ProviderCode.STRIPE);
            log.debug("[CardRoutingStrategy] High-value payment detected — STRIPE prioritised");
        }

        // Honor client preferred provider: move it to the front of the list
        if (context.getPreferredProvider() != null) {
            ProviderCode preferred = context.getPreferredProvider();
            if (healthyProviders.contains(preferred)) {
                healthyProviders.remove(preferred);
                healthyProviders.add(0, preferred);
                log.debug("[CardRoutingStrategy] Preferred provider [{}] moved to front", preferred);
            } else {
                log.warn("[CardRoutingStrategy] Preferred provider [{}] is not available or not healthy", preferred);
            }
        }

        log.info("[CardRoutingStrategy] Final provider order for CARD payment: {}", healthyProviders);
        return healthyProviders;
    }

    private boolean isHealthy(ProviderCode code) {
        return providerRegistry.findProvider(code)
                .map(PaymentProvider::isHealthy)
                .orElse(false);
    }

    private boolean isHighValue(RoutingContext context) {
        return context.getAmount() != null
                && "USD".equalsIgnoreCase(context.getCurrency())
                && context.getAmount().compareTo(HIGH_VALUE_THRESHOLD) >= 0;
    }
}

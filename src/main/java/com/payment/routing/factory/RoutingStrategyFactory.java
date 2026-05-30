package com.payment.routing.factory;

import com.payment.exception.RoutingException;
import com.payment.model.enums.PaymentMethod;
import com.payment.routing.strategy.RoutingStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Factory that maps each {@link PaymentMethod} to its corresponding {@link RoutingStrategy}.
 *
 * <h3>Factory Pattern</h3>
 * Spring injects all {@link RoutingStrategy} implementations at startup.
 * This factory builds the method → strategy map automatically, so adding a new
 * strategy bean (e.g., {@code WalletRoutingStrategy}) requires zero changes here.
 *
 * <h3>Usage</h3>
 * <pre>
 *   RoutingStrategy strategy = factory.getStrategy(PaymentMethod.CARD);
 *   List&lt;ProviderCode&gt; providers = strategy.selectProviders(context);
 * </pre>
 */
@Slf4j
@Component
public class RoutingStrategyFactory {

    private final Map<PaymentMethod, RoutingStrategy> strategyMap;

    public RoutingStrategyFactory(List<RoutingStrategy> strategies) {
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(RoutingStrategy::getSupportedMethod, Function.identity()));
        log.info("Registered {} routing strategies: {}",
                strategyMap.size(), strategyMap.keySet());
    }

    /**
     * Resolves the routing strategy for the given payment method.
     *
     * @param paymentMethod the method to route
     * @return the appropriate strategy
     * @throws RoutingException if no strategy is registered for the method
     */
    public RoutingStrategy getStrategy(PaymentMethod paymentMethod) {
        RoutingStrategy strategy = strategyMap.get(paymentMethod);
        if (strategy == null) {
            log.error("No routing strategy registered for payment method: {}", paymentMethod);
            throw new RoutingException(paymentMethod);
        }
        log.debug("Resolved routing strategy [{}] for method [{}]",
                strategy.getClass().getSimpleName(), paymentMethod);
        return strategy;
    }

    /**
     * Returns all registered strategies — useful for health and capability endpoints.
     */
    public Map<PaymentMethod, RoutingStrategy> getAllStrategies() {
        return Map.copyOf(strategyMap);
    }
}

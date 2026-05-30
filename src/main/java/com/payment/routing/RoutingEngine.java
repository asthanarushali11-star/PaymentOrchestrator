package com.payment.routing;

import com.payment.exception.RoutingException;
import com.payment.model.enums.ProviderCode;
import com.payment.routing.factory.RoutingStrategyFactory;
import com.payment.routing.strategy.RoutingStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Entry point for the routing subsystem.
 *
 * <p>The engine delegates provider selection to the appropriate {@link RoutingStrategy}
 * (obtained from {@link RoutingStrategyFactory}) and validates the result.
 *
 * <h3>Responsibilities</h3>
 * <ul>
 *   <li>Translate a {@link RoutingContext} into an ordered {@link ProviderCode} list.</li>
 *   <li>Validate that at least one provider is available before returning.</li>
 *   <li>Log routing decisions for observability.</li>
 * </ul>
 *
 * <p>This class is intentionally thin — all strategy logic lives in the strategy implementations.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoutingEngine {

    private final RoutingStrategyFactory strategyFactory;

    /**
     * Resolves the ordered list of payment providers for the given routing context.
     *
     * @param context all routing-relevant information about the payment
     * @return non-empty ordered list of providers to attempt
     * @throws RoutingException if no providers are available for the requested method
     */
    public List<ProviderCode> route(RoutingContext context) {
        log.info("[RoutingEngine] Routing payment method={}, amount={} {}",
                context.getPaymentMethod(), context.getAmount(), context.getCurrency());

        RoutingStrategy strategy = strategyFactory.getStrategy(context.getPaymentMethod());

        List<ProviderCode> providers = strategy.selectProviders(context);

        if (providers == null || providers.isEmpty()) {
            log.error("[RoutingEngine] No providers returned by strategy [{}] for method [{}]",
                    strategy.getClass().getSimpleName(), context.getPaymentMethod());
            throw new RoutingException(context.getPaymentMethod());
        }

        log.info("[RoutingEngine] Routing result: {} → {}", context.getPaymentMethod(), providers);
        return providers;
    }
}

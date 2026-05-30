package com.payment.routing.strategy;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import com.payment.routing.RoutingContext;

import java.util.List;

/**
 * Strategy interface for payment provider selection.
 *
 * <h3>Strategy Pattern</h3>
 * Each implementation encapsulates the routing algorithm for a specific payment method.
 * New payment methods (e.g., BNPL, crypto) are supported by adding a new implementation
 * without modifying any existing code — Open/Closed Principle.
 *
 * <p>The {@link com.payment.routing.factory.RoutingStrategyFactory} maps each
 * {@link PaymentMethod} to exactly one strategy at runtime.
 */
public interface RoutingStrategy {

    /**
     * Returns the payment method this strategy handles.
     */
    PaymentMethod getSupportedMethod();

    /**
     * Determines the ordered list of providers to attempt for the given context.
     *
     * <p>The list is ordered by preference — the {@link com.payment.retry.RetryExecutor}
     * tries each provider in sequence, failing over if the current one is unavailable.
     *
     * @param context all routing-relevant data about the payment
     * @return non-empty ordered list of provider codes; never {@code null}
     */
    List<ProviderCode> selectProviders(RoutingContext context);
}

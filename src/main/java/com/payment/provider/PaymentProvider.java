package com.payment.provider;

import com.payment.model.enums.ProviderCode;
import com.payment.retry.RetryExecutor;

/**
 * Provider Connector interface — the Adapter boundary between the orchestrator and
 * each external payment network (Stripe, Razorpay, Google Pay, PhonePe, etc.).
 *
 * <h3>Design Principles</h3>
 * <ul>
 *   <li>Each implementation is responsible for translating {@link ProviderRequest}
 *       into the provider's own API contract and mapping the response back to
 *       {@link ProviderResponse}.</li>
 *   <li>Implementations must be stateless and thread-safe.</li>
 *   <li>Network I/O should never be retried internally — transient failures are
 *       signalled via {@link ProviderResponse#isRetryable()} and handled by
 *       {@link RetryExecutor}.</li>
 * </ul>
 */
public interface PaymentProvider {

    /**
     * Returns the unique code that identifies this provider connector.
     * Used by {@link ProviderRegistry} to index the bean.
     */
    ProviderCode getProviderCode();

    /**
     * Submits a payment to the external provider.
     *
     * @param request normalised payment request
     * @return normalised provider response — never {@code null}
     */
    ProviderResponse charge(ProviderRequest request);

    /**
     * Checks whether this connector is currently healthy and capable of accepting requests.
     * Called by the routing engine to filter out unavailable providers before routing.
     *
     * @return {@code true} if the connector is healthy
     */
    default boolean isHealthy() {
        return true;   // override in real connectors to call a provider health endpoint
    }
}

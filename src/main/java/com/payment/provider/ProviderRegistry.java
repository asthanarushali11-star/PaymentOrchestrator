package com.payment.provider;

import com.payment.model.enums.ProviderCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Registry (Service Locator) that indexes all {@link PaymentProvider} beans by their
 * {@link ProviderCode}.
 *
 * <p>Spring auto-wires every {@link PaymentProvider} implementation into this component
 * at startup. Adding a new provider connector requires only implementing the interface —
 * no changes needed here.
 */
@Slf4j
@Component
public class ProviderRegistry {

    /** Map from ProviderCode → connector bean. Built once at startup. */
    private final Map<ProviderCode, PaymentProvider> providers;

    public ProviderRegistry(List<PaymentProvider> providerList) {
        this.providers = providerList.stream()
                .collect(Collectors.toMap(PaymentProvider::getProviderCode, Function.identity()));
        log.info("Registered {} payment providers: {}",
                providers.size(),
                providers.keySet());
    }

    /**
     * Returns the connector for the given code.
     *
     * @param code provider identifier
     * @return the connector
     * @throws IllegalArgumentException if no connector is registered for the given code
     */
    public PaymentProvider getProvider(ProviderCode code) {
        PaymentProvider provider = providers.get(code);
        if (provider == null) {
            throw new IllegalArgumentException("No connector registered for provider: " + code);
        }
        return provider;
    }

    /**
     * Returns the connector wrapped in an {@link Optional} — useful for health checks.
     */
    public Optional<PaymentProvider> findProvider(ProviderCode code) {
        return Optional.ofNullable(providers.get(code));
    }

    /**
     * Returns all registered providers — useful for health dashboard.
     */
    public Map<ProviderCode, PaymentProvider> getAllProviders() {
        return Map.copyOf(providers);
    }
}

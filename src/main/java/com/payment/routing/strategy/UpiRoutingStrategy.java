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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Routing strategy for {@link PaymentMethod#UPI} payments.
 *
 * <h3>Routing Logic</h3>
 * <ol>
 *   <li>Returns healthy UPI providers in the priority order from config
 *       ({@code payment.routing.upi.providers}).</li>
 *   <li>Provider selection is VPA-handle-aware: {@code @okicici} is routed to
 *       Google Pay first, while {@code @ybl} prefers PhonePe — demonstrating
 *       handle-based routing (extensible hook).</li>
 *   <li>Client {@code preferredProvider} is honoured if healthy.</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UpiRoutingStrategy implements RoutingStrategy {

    private final RoutingProperties routingProperties;
    private final ProviderRegistry providerRegistry;

    @Override
    public PaymentMethod getSupportedMethod() {
        return PaymentMethod.UPI;
    }

    @Override
    public List<ProviderCode> selectProviders(RoutingContext context) {
        List<ProviderCode> configuredProviders = routingProperties.getUpi().getProviders();

        // Filter to healthy providers only
        List<ProviderCode> healthyProviders = configuredProviders.stream()
                .filter(this::isHealthy)
                .collect(Collectors.toCollection(ArrayList::new));

        log.debug("[UpiRoutingStrategy] Healthy UPI providers: {}", healthyProviders);

        // VPA handle-based routing
        applyVpaHandleRouting(context, healthyProviders);

        // Honor client preferred provider
        if (context.getPreferredProvider() != null) {
            ProviderCode preferred = context.getPreferredProvider();
            if (healthyProviders.contains(preferred)) {
                healthyProviders.remove(preferred);
                healthyProviders.add(0, preferred);
                log.debug("[UpiRoutingStrategy] Preferred provider [{}] moved to front", preferred);
            } else {
                log.warn("[UpiRoutingStrategy] Preferred provider [{}] not available", preferred);
            }
        }

        log.info("[UpiRoutingStrategy] Final provider order for UPI payment: {}", healthyProviders);
        return healthyProviders;
    }

    /**
     * Routes based on UPI VPA handle when present in metadata.
     * This is an extensible hook for handle-specific provider affinity.
     */
    private void applyVpaHandleRouting(RoutingContext context, List<ProviderCode> providers) {
        if (context.getMetadata() == null) return;

        String vpa = context.getMetadata().get("upiVpa");
        if (vpa == null || !vpa.contains("@")) return;

        String handle = vpa.substring(vpa.indexOf('@') + 1).toLowerCase();

        ProviderCode preferred = switch (handle) {
            case "okicici", "oksbi", "okaxis", "okhdfcbank" -> ProviderCode.GOOGLE_PAY;
            case "ybl", "ibl", "axl"                        -> ProviderCode.PHONE_PE;
            case "razorpay"                                  -> ProviderCode.RAZORPAY;
            default                                          -> null;
        };

        if (preferred != null && providers.contains(preferred)) {
            providers.remove(preferred);
            providers.add(0, preferred);
            log.debug("[UpiRoutingStrategy] VPA handle '@{}' mapped to preferred provider [{}]",
                    handle, preferred);
        }
    }

    private boolean isHealthy(ProviderCode code) {
        return providerRegistry.findProvider(code)
                .map(PaymentProvider::isHealthy)
                .orElse(false);
    }
}

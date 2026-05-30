package com.payment.routing;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.ProviderCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Carries all contextual information needed by a {@link strategy.RoutingStrategy}
 * to make an informed provider selection decision.
 *
 * <p>Designed as an extensible value object — add new fields (e.g., country,
 * risk score, customer segment) without touching existing strategy implementations.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoutingContext {

    /** Payment method for which a provider must be selected. */
    private PaymentMethod paymentMethod;

    /** Transaction amount (used for limit-aware routing). */
    private BigDecimal amount;

    /** ISO 4217 currency code. */
    private String currency;

    /** Merchant identifier (used for merchant-specific overrides). */
    private String merchantId;

    /**
     * Optional: client-requested provider (overrides strategy result if healthy).
     * If null, the strategy picks the best provider automatically.
     */
    private ProviderCode preferredProvider;

    /**
     * Customer's country code (ISO 3166-1 alpha-2) — used for geo-aware routing.
     */
    private String countryCode;

    /** Arbitrary pass-through metadata from the payment request. */
    private Map<String, String> metadata;
}

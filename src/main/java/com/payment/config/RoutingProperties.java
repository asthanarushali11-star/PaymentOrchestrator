package com.payment.config;

import com.payment.model.enums.ProviderCode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Routing configuration bound from {@code payment.routing.*} in application.yml.
 * Defines the ordered provider preference list per payment method.
 */
@Data
@ConfigurationProperties(prefix = "payment.routing")
public class RoutingProperties {

    private MethodConfig card = new MethodConfig();
    private MethodConfig upi  = new MethodConfig();

    @Data
    public static class MethodConfig {
        /**
         * Ordered list of providers to try for this payment method.
         * The routing strategy uses this list as the initial priority order.
         */
        private List<ProviderCode> providers = new ArrayList<>();
    }
}

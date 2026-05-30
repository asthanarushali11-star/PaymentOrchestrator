package com.payment.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Idempotency store configuration bound from {@code payment.idempotency.*} in application.yml.
 */
@Data
@ConfigurationProperties(prefix = "payment.idempotency")
public class IdempotencyProperties {

    /** TTL (hours) for idempotency records in Redis. Default: 24 h. */
    private long ttlHours = 24;

    /** TTL (seconds) for the distributed processing lock. Default: 30 s. */
    private long lockTtlSeconds = 30;

    /** Redis key prefix for idempotency records. */
    private String keyPrefix = "payment:idempotency:";

    /** Redis key prefix for distributed locks. */
    private String lockPrefix = "payment:lock:";

    /** Redis key prefix for payment status cache. */
    private String statusCachePrefix = "payment:status:";

    /** TTL (minutes) for the payment status read cache. Default: 5 min. */
    private long statusCacheTtlMinutes = 5;
}

package com.payment.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Retry / failover configuration bound from {@code payment.retry.*} in application.yml.
 */
@Data
@ConfigurationProperties(prefix = "payment.retry")
public class RetryProperties {

    /** Maximum attempts per provider before failing over to the next. Default: 3. */
    private int maxAttempts = 3;

    /** Initial backoff in milliseconds between retries. Default: 300 ms. */
    private long initialBackoffMs = 300;

    /** Whether to apply exponential backoff (backoff * attempt^2). Default: true. */
    private boolean exponentialBackoff = true;

    /** Upper cap on backoff duration in milliseconds. Default: 5000 ms. */
    private long maxBackoffMs = 5000;
}

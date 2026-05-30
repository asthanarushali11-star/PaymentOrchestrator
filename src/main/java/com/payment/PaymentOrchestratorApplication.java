package com.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * Entry point for the Walmart Payment Orchestration Platform.
 *
 * <p>This service provides a unified, provider-agnostic payment API that routes
 * transactions through the optimal payment provider using configurable strategies,
 * with full idempotency guarantees and retry/failover support.
 *
 * <p>Architecture layers (top → bottom):
 * <pre>
 *   Client
 *     │
 *   PaymentController          — HTTP interface & input validation
 *     │
 *   PaymentOrchestrationEngine — Coordinates the full payment lifecycle
 *     │
 *   PaymentService             — Core business logic & state management
 *     │
 *   RoutingEngine              — Provider selection via pluggable strategies
 *     │
 *   RetryExecutor              — Retry + failover across provider list
 *     │
 *   PaymentProvider            — Thin connectors per payment provider
 *     │
 *   PaymentRepository (JPA)    — Durable payment records
 *   IdempotencyService (Redis) — At-most-once execution guarantee
 * </pre>
 */
@SpringBootApplication
@EnableJpaAuditing
@ConfigurationPropertiesScan("com.payment")
public class PaymentOrchestratorApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentOrchestratorApplication.class, args);
    }
}

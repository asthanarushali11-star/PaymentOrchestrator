package com.payment.idempotency;

import com.payment.model.enums.PaymentStatus;
import com.payment.model.response.PaymentResponse;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * Value object stored in Redis for each idempotency key.
 *
 * <p>Stored as JSON under the key {@code payment:idempotency:{key}} with a
 * configurable TTL (default 24 h). During the short window while a request is
 * being processed, a separate distributed lock key prevents duplicate concurrent
 * executions of the same idempotency key.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyRecord implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Idempotency key supplied by the client. */
    private String idempotencyKey;

    /** Internal payment identifier created during first processing. */
    private String paymentId;

    /** Request fingerprint (hash of critical request fields) for conflict detection. */
    private String requestFingerprint;

    /** Current status at the time this record was last written. */
    private PaymentStatus status;

    /** Full payment response — populated once the payment reaches a terminal state. */
    private PaymentResponse cachedResponse;

    /** When this record was first created (epoch ms). */
    private Instant createdAt;

    /** When this record was last updated. */
    private Instant updatedAt;
}

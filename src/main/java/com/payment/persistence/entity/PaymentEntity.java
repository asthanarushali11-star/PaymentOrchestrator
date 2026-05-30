package com.payment.persistence.entity;

import com.payment.model.enums.PaymentMethod;
import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA entity representing a durable payment record.
 *
 * <p>Each row corresponds to exactly one payment request. Status transitions
 * are recorded as append-only audit events in {@link PaymentAuditEntity}.
 *
 * <h3>Database Table: {@code payments}</h3>
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "payments", indexes = {
        @Index(name = "idx_payments_merchant_ref", columnList = "merchant_id, merchant_reference"),
        @Index(name = "idx_payments_idempotency_key", columnList = "idempotency_key", unique = true),
        @Index(name = "idx_payments_status", columnList = "status"),
        @Index(name = "idx_payments_created_at", columnList = "created_at")
})
@EntityListeners(AuditingEntityListener.class)
public class PaymentEntity {

    /** UUID-based primary key — never auto-increment to allow pre-generation. */
    @Id
    @Column(name = "payment_id", nullable = false, updatable = false, length = 36)
    private String paymentId;

    /** Merchant / tenant identifier for multi-tenancy. */
    @Column(name = "merchant_id", nullable = false, length = 64)
    private String merchantId;

    /** Merchant's own order/reference ID. */
    @Column(name = "merchant_reference", nullable = false, length = 128)
    private String merchantReference;

    /** Client-supplied idempotency key (unique constraint). */
    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128, unique = true)
    private String idempotencyKey;

    /** Transaction amount. */
    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    /** ISO 4217 currency code. */
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    /** Payment method used. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 32)
    private PaymentMethod paymentMethod;

    /** Current lifecycle status. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentStatus status;

    /** Provider that successfully processed the payment (null until SUCCESS). */
    @Enumerated(EnumType.STRING)
    @Column(name = "processed_by", length = 32)
    private ProviderCode processedBy;

    /** Provider's own transaction reference. */
    @Column(name = "provider_transaction_id", length = 128)
    private String providerTransactionId;

    /** Human-readable status message or failure reason. */
    @Column(name = "status_message", length = 512)
    private String statusMessage;

    /**
     * Serialised JSON of provider attempt log.
     * Stored as TEXT to avoid schema coupling; deserialized in the service layer.
     */
    @Column(name = "attempt_log", columnDefinition = "TEXT")
    private String attemptLog;

    /** JPA audit: when this record was first created. */
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** JPA audit: when this record was last updated. */
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Version column for optimistic locking — prevents lost updates under concurrent retries. */
    @Version
    @Column(name = "version")
    private Long version;

    /** Child audit events (append-only). Loaded lazily to avoid N+1 on list queries. */
    @OneToMany(mappedBy = "payment", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @Builder.Default
    private List<PaymentAuditEntity> auditEvents = new ArrayList<>();
}

package com.payment.persistence.entity;

import com.payment.model.enums.PaymentStatus;
import com.payment.model.enums.ProviderCode;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;

/**
 * Append-only audit log of every status transition for a payment.
 *
 * <p>This table acts as an immutable event log (event-sourcing lite pattern),
 * enabling full payment lifecycle reconstruction and dispute investigation.
 *
 * <h3>Database Table: {@code payment_audit}</h3>
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "payment_audit", indexes = {
        @Index(name = "idx_audit_payment_id", columnList = "payment_id"),
        @Index(name = "idx_audit_created_at", columnList = "created_at")
})
@EntityListeners(AuditingEntityListener.class)
public class PaymentAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "audit_id")
    private Long auditId;

    /** Parent payment — foreign key to {@link PaymentEntity}. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false, updatable = false)
    private PaymentEntity payment;

    /** Status before this transition. */
    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 32)
    private PaymentStatus fromStatus;

    /** Status after this transition. */
    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 32)
    private PaymentStatus toStatus;

    /** Provider involved in this event (may be null for pre-routing transitions). */
    @Enumerated(EnumType.STRING)
    @Column(name = "provider", length = 32)
    private ProviderCode provider;

    /** Human-readable description of the event (e.g., "Retrying after transient error from STRIPE"). */
    @Column(name = "event_description", length = 512)
    private String eventDescription;

    /** Attempt number within the retry/failover sequence. */
    @Column(name = "attempt_number")
    private Integer attemptNumber;

    /** When this event occurred. */
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}

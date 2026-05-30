package com.payment.persistence.repository;

import com.payment.persistence.entity.PaymentAuditEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * JPA repository for {@link PaymentAuditEntity}.
 *
 * <p>All audit records are append-only — no updates or deletes should be issued.
 */
@Repository
public interface PaymentAuditRepository extends JpaRepository<PaymentAuditEntity, Long> {

    /**
     * Returns the full ordered audit trail for a payment, oldest event first.
     * Used by the fetch API to reconstruct the payment lifecycle.
     */
    List<PaymentAuditEntity> findByPayment_PaymentIdOrderByCreatedAtAsc(String paymentId);

    /**
     * Returns the count of audit events for a payment — useful for retry count checks.
     */
    long countByPayment_PaymentId(String paymentId);
}

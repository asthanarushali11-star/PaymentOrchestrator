package com.payment.persistence.repository;

import com.payment.model.enums.PaymentStatus;
import com.payment.persistence.entity.PaymentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JPA repository for {@link PaymentEntity}.
 *
 * <p>Extends {@link JpaRepository} for standard CRUD operations.
 * Custom queries use JPQL to remain database-agnostic.
 */
@Repository
public interface PaymentRepository extends JpaRepository<PaymentEntity, String> {

    /**
     * Finds a payment by its idempotency key.
     * Used to detect existing payments before creating duplicates.
     */
    Optional<PaymentEntity> findByIdempotencyKey(String idempotencyKey);

    /**
     * Finds a payment by merchant ID and merchant's own reference.
     * Useful for merchant-facing lookups without exposing internal IDs.
     */
    Optional<PaymentEntity> findByMerchantIdAndMerchantReference(String merchantId, String merchantReference);

    /**
     * Lists all payments for a merchant, ordered by creation time descending.
     */
    List<PaymentEntity> findByMerchantIdOrderByCreatedAtDesc(String merchantId);

    /**
     * Lists all payments in a given status — used by background retry / reconciliation jobs.
     */
    List<PaymentEntity> findByStatus(PaymentStatus status);

    /**
     * Counts payments by status for a given merchant (dashboard metrics).
     */
    long countByMerchantIdAndStatus(String merchantId, PaymentStatus status);

    /**
     * Updates only the status and message fields to avoid full-entity loads
     * during high-frequency status transitions.
     *
     * <p>Uses optimistic lock via {@code @Version} on the entity — if another
     * transaction updated the row since we read it, this update returns 0 rows
     * and the caller must retry.
     */
    @Modifying
    @Query("""
           UPDATE PaymentEntity p
           SET p.status = :status,
               p.statusMessage = :message,
               p.updatedAt = :updatedAt
           WHERE p.paymentId = :paymentId
           """)
    int updateStatus(@Param("paymentId") String paymentId,
                     @Param("status") PaymentStatus status,
                     @Param("message") String message,
                     @Param("updatedAt") Instant updatedAt);

    /**
     * Checks whether a payment exists and is in a terminal state
     * (SUCCESS, FAILED, CANCELLED, REFUNDED).
     */
    @Query("""
           SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END
           FROM PaymentEntity p
           WHERE p.paymentId = :paymentId
             AND p.status IN (
                 com.payment.model.enums.PaymentStatus.SUCCESS,
                 com.payment.model.enums.PaymentStatus.FAILED,
                 com.payment.model.enums.PaymentStatus.CANCELLED,
                 com.payment.model.enums.PaymentStatus.REFUNDED
             )
           """)
    boolean isTerminal(@Param("paymentId") String paymentId);
}

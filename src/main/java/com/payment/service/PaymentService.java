package com.payment.service;

import com.payment.model.request.CreatePaymentRequest;
import com.payment.model.response.PaymentResponse;

/**
 * Core payment service contract.
 *
 * <p>Implementations own:
 * <ul>
 *   <li>Payment record lifecycle (create, update, fetch).</li>
 *   <li>Routing engine invocation.</li>
 *   <li>Provider execution via RetryExecutor.</li>
 *   <li>Audit event recording.</li>
 *   <li>Status cache management.</li>
 * </ul>
 *
 * <p>Idempotency is handled at the orchestration layer — the service may
 * assume that duplicate-key checks have already been performed.
 */
public interface PaymentService {

    /**
     * Creates and processes a new payment.
     *
     * @param request        validated payment request
     * @param idempotencyKey client-supplied unique key for this request
     * @return the resulting payment response
     */
    PaymentResponse createPayment(CreatePaymentRequest request, String idempotencyKey);

    /**
     * Retrieves the current state of an existing payment.
     *
     * @param paymentId internal payment identifier
     * @return the current payment response
     * @throws com.payment.exception.PaymentNotFoundException if not found
     */
    PaymentResponse getPayment(String paymentId);

    /**
     * Retrieves a payment by merchant ID and merchant reference.
     *
     * @param merchantId        merchant identifier
     * @param merchantReference merchant's own order reference
     * @return the current payment response
     * @throws com.payment.exception.PaymentNotFoundException if not found
     */
    PaymentResponse getPaymentByMerchantReference(String merchantId, String merchantReference);
}

package com.payment.exception;

import com.payment.model.enums.ProviderCode;
import org.springframework.http.HttpStatus;

/**
 * Thrown when a payment provider connector encounters an error.
 *
 * <p>Distinguishes between <em>transient</em> errors (retry-eligible) and
 * <em>permanent</em> errors (failover to next provider immediately).
 */
public class ProviderException extends PaymentException {

    private final ProviderCode provider;
    private final boolean transient_;   // true = retry; false = failover immediately

    public ProviderException(ProviderCode provider, String message, boolean isTransient) {
        super(
            isTransient ? "PROVIDER_TRANSIENT_ERROR" : "PROVIDER_PERMANENT_ERROR",
            "[" + provider.name() + "] " + message,
            HttpStatus.BAD_GATEWAY
        );
        this.provider = provider;
        this.transient_ = isTransient;
    }

    public ProviderException(ProviderCode provider, String message, boolean isTransient, Throwable cause) {
        super(
            isTransient ? "PROVIDER_TRANSIENT_ERROR" : "PROVIDER_PERMANENT_ERROR",
            "[" + provider.name() + "] " + message,
            HttpStatus.BAD_GATEWAY,
            cause
        );
        this.provider = provider;
        this.transient_ = isTransient;
    }

    public ProviderCode getProvider() {
        return provider;
    }

    public boolean isTransient() {
        return transient_;
    }
}

package com.payment.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Generic API envelope returned for every HTTP response.
 *
 * <pre>
 * {
 *   "success": true,
 *   "data": { ... },
 *   "error": null,
 *   "timestamp": "2025-01-01T00:00:00Z"
 * }
 * </pre>
 *
 * @param <T> type of the payload held in {@code data}
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    private boolean success;
    private T data;
    private ErrorDetail error;
    private Instant timestamp;

    // ─── Factory helpers ──────────────────────────────────────────────────────

    public static <T> ApiResponse<T> ok(T data) {
        return ApiResponse.<T>builder()
                .success(true)
                .data(data)
                .timestamp(Instant.now())
                .build();
    }

    public static <T> ApiResponse<T> fail(String code, String message) {
        return ApiResponse.<T>builder()
                .success(false)
                .error(ErrorDetail.builder()
                        .code(code)
                        .message(message)
                        .build())
                .timestamp(Instant.now())
                .build();
    }

    public static <T> ApiResponse<T> fail(String code, String message, List<String> fieldErrors) {
        return ApiResponse.<T>builder()
                .success(false)
                .error(ErrorDetail.builder()
                        .code(code)
                        .message(message)
                        .fieldErrors(fieldErrors)
                        .build())
                .timestamp(Instant.now())
                .build();
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Nested error detail
    // ──────────────────────────────────────────────────────────────────────────

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ErrorDetail {
        /** Machine-readable error code (e.g., PAYMENT_NOT_FOUND, IDEMPOTENCY_CONFLICT). */
        private String code;
        /** Human-readable error description. */
        private String message;
        /** Optional per-field validation errors. */
        private List<String> fieldErrors;
    }
}

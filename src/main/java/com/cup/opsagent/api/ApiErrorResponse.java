package com.cup.opsagent.api;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;

public record ApiErrorResponse(
        String code,
        String message,
        int status,
        String path,
        String requestId,
        Instant timestamp,
        Map<String, Object> details
) {
    public ApiErrorResponse {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        message = message == null ? "" : message;
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("status must be an error HTTP status");
        }
        path = path == null ? "" : path;
        requestId = requestId == null ? "" : requestId;
        timestamp = timestamp == null ? Instant.now() : timestamp;
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static ApiErrorResponse of(String code, String message, int status, String path) {
        return new ApiErrorResponse(code, message, status, path, "", Instant.now(), Map.of());
    }

    public static ApiErrorResponse of(String code, String message, int status, String path, Map<String, Object> details) {
        return new ApiErrorResponse(code, message, status, path, "", Instant.now(), details);
    }

    public static ApiErrorResponse of(String code, String message, int status, HttpServletRequest request) {
        return new ApiErrorResponse(code, message, status, request.getRequestURI(),
                RequestCorrelationFilter.current(request), Instant.now(), Map.of());
    }

    public static ApiErrorResponse of(
            String code, String message, int status, HttpServletRequest request, Map<String, Object> details) {
        return new ApiErrorResponse(code, message, status, request.getRequestURI(),
                RequestCorrelationFilter.current(request), Instant.now(), details);
    }
}

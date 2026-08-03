package com.cup.opsagent.api;

import com.cup.opsagent.rag.RagProviderErrorCode;
import com.cup.opsagent.rag.RagProviderException;
import com.cup.opsagent.auth.InvalidActorClaimsException;
import com.cup.opsagent.planner.llm.provider.LlmProviderErrorCode;
import com.cup.opsagent.planner.llm.provider.LlmProviderException;
import com.cup.opsagent.ratelimit.RateLimitExceededException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import com.cup.opsagent.planner.llm.provider.LlmSafeLogSanitizer;

@RestControllerAdvice
public class GlobalApiExceptionHandler {

    @ExceptionHandler(InvalidActorClaimsException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidActorClaims(InvalidActorClaimsException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "INVALID_IDENTITY", "authenticated token contains invalid identity claims", request);
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<ApiErrorResponse> handleSecurityException(SecurityException exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "ACCESS_DENIED", exception.getMessage(), request);
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(NoSuchElementException exception, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", safeMessage(exception, "resource not found"), request);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(IllegalStateException exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "STATE_CONFLICT", exception.getMessage(), request);
    }

    @ExceptionHandler({IllegalArgumentException.class, ConstraintViolationException.class, HandlerMethodValidationException.class})
    public ResponseEntity<ApiErrorResponse> handleBadRequest(RuntimeException exception, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", exception.getMessage(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException exception, HttpServletRequest request) {
        Map<String, Object> details = new LinkedHashMap<>();
        for (FieldError fieldError : exception.getBindingResult().getFieldErrors()) {
            details.put(fieldError.getField(), fieldError.getDefaultMessage() == null ? "invalid value" : fieldError.getDefaultMessage());
        }
        ApiErrorResponse response = ApiErrorResponse.of(
                "VALIDATION_FAILED",
                "request validation failed",
                HttpStatus.BAD_REQUEST.value(),
                request,
                details
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(RagProviderException.class)
    public ResponseEntity<ApiErrorResponse> handleRagProviderException(RagProviderException exception, HttpServletRequest request) {
        HttpStatus status = ragProviderStatus(exception.code());
        return error(status, exception.code().name(), exception.getMessage(), request);
    }

    @ExceptionHandler(LlmProviderException.class)
    public ResponseEntity<ApiErrorResponse> handleLlmProviderException(
            LlmProviderException exception,
            HttpServletRequest request
    ) {
        HttpStatus status = llmProviderStatus(exception.code());
        String code = exception.code() == null ? "LLM_PROVIDER_ERROR" : exception.code().name();
        return error(status, code, exception.getMessage(), request);
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleRateLimit(
            RateLimitExceededException exception,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", Long.toString(exception.retryAfterSeconds()))
                .body(ApiErrorResponse.of(
                        "RATE_LIMITED", "request rate limit exceeded",
                        HttpStatus.TOO_MANY_REQUESTS.value(), request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "internal server error", request);
    }

    private HttpStatus ragProviderStatus(RagProviderErrorCode code) {
        if (code == null) {
            return HttpStatus.BAD_GATEWAY;
        }
        return switch (code) {
            case RAG_PROVIDER_MISCONFIGURED -> HttpStatus.BAD_REQUEST;
            case RAG_PROVIDER_UNAUTHORIZED -> HttpStatus.BAD_GATEWAY;
            case RAG_PROVIDER_TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case RAG_PROVIDER_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case RAG_PROVIDER_BAD_REQUEST -> HttpStatus.BAD_GATEWAY;
            case RAG_PROVIDER_SERVER_ERROR, RAG_PROVIDER_BAD_RESPONSE, RAG_PROVIDER_UNSUPPORTED -> HttpStatus.BAD_GATEWAY;
        };
    }

    private HttpStatus llmProviderStatus(LlmProviderErrorCode code) {
        if (code == null) {
            return HttpStatus.BAD_GATEWAY;
        }
        return switch (code) {
            case LLM_PROVIDER_DISABLED, LLM_PROVIDER_MISCONFIGURED -> HttpStatus.BAD_REQUEST;
            case LLM_PROVIDER_TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case LLM_PROVIDER_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case LLM_PROVIDER_UNAUTHORIZED, LLM_PROVIDER_BAD_REQUEST, LLM_PROVIDER_SERVER_ERROR,
                    LLM_PROVIDER_BAD_RESPONSE, LLM_PROVIDER_EMPTY_RESPONSE,
                    LLM_PROVIDER_UNSUPPORTED_RESPONSE_FORMAT, LLM_PROVIDER_RESPONSE_TOO_LARGE ->
                    HttpStatus.BAD_GATEWAY;
        };
    }

    private ResponseEntity<ApiErrorResponse> error(HttpStatus status, String code, String message, HttpServletRequest request) {
        return ResponseEntity.status(status).body(ApiErrorResponse.of(
                code, safeMessage(message, status.getReasonPhrase()), status.value(), request));
    }

    private String safeMessage(Throwable throwable, String fallback) {
        return throwable == null ? fallback : safeMessage(throwable.getMessage(), fallback);
    }

    private String safeMessage(String message, String fallback) {
        String sanitized = LlmSafeLogSanitizer.sanitizeForException(message);
        return sanitized.isBlank() ? fallback : sanitized;
    }
}

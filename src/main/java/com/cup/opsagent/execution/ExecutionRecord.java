package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolIdempotency;

import java.time.Instant;
import java.util.Map;

public record ExecutionRecord(
        String executionId,
        String idempotencyKey,
        String leaseId,
        String approvalId,
        String traceId,
        String actionHash,
        String toolName,
        Map<String, Object> arguments,
        ToolIdempotency idempotency,
        ExecutionStatus status,
        String workerId,
        Instant lockExpiresAt,
        Instant heartbeatAt,
        Instant createdAt,
        Instant updatedAt,
        Instant startedAt,
        Instant completedAt,
        Boolean executionSuccess,
        Boolean verified,
        String failureCode,
        String verificationReason,
        String recoveryReason
) {
    public ExecutionRecord {
        requireText(executionId, "executionId");
        requireText(idempotencyKey, "idempotencyKey");
        requireText(leaseId, "leaseId");
        requireText(approvalId, "approvalId");
        requireText(traceId, "traceId");
        requireText(actionHash, "actionHash");
        requireText(toolName, "toolName");
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        if (idempotency == null || status == null) {
            throw new IllegalArgumentException("idempotency and status are required");
        }
        workerId = workerId == null ? "" : workerId;
        createdAt = createdAt == null ? Instant.now() : createdAt;
        updatedAt = updatedAt == null ? createdAt : updatedAt;
        failureCode = failureCode == null ? "" : failureCode;
        verificationReason = verificationReason == null ? "" : verificationReason;
        recoveryReason = recoveryReason == null ? "" : recoveryReason;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}

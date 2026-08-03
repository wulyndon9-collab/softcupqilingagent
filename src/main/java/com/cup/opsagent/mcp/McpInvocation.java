package com.cup.opsagent.mcp;

import java.time.Instant;
import java.util.Map;

public record McpInvocation(
        String idempotencyKey,
        String sessionRef,
        String actorId,
        String toolName,
        String toolVersion,
        Map<String, Object> arguments,
        String traceId,
        String approvalId,
        String executionId,
        McpInvocationStatus status,
        Map<String, Object> result,
        Instant createdAt,
        Instant updatedAt
) {
    public McpInvocation {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        result = result == null ? Map.of() : Map.copyOf(result);
        approvalId = approvalId == null ? "" : approvalId;
        executionId = executionId == null ? "" : executionId;
    }
}

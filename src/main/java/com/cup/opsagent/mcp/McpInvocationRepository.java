package com.cup.opsagent.mcp;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Optional;

public interface McpInvocationRepository {
    CreateResult createOrGet(McpInvocation invocation);

    Optional<McpInvocation> find(String idempotencyKey);

    Optional<McpInvocation> findByTrace(String traceId);

    List<McpInvocation> list(int limit);

    McpInvocation setApproval(String idempotencyKey, String approvalId, Instant updatedAt);

    McpInvocation setExecution(String idempotencyKey, String executionId, Instant updatedAt);

    McpInvocation finish(
            String idempotencyKey,
            McpInvocationStatus status,
            Map<String, Object> result,
            Instant updatedAt
    );

    record CreateResult(McpInvocation invocation, boolean created) {
    }
}

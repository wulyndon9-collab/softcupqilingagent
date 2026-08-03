package com.cup.opsagent.mcp;

import java.time.Instant;
import java.util.Map;

public record McpToolCallOutcome(
        String status,
        String traceId,
        String approvalId,
        String executionId,
        String actionHash,
        Instant expiresAt,
        String statusResourceUri,
        Map<String, Object> result
) {
    public McpToolCallOutcome {
        approvalId = approvalId == null ? "" : approvalId;
        executionId = executionId == null ? "" : executionId;
        actionHash = actionHash == null ? "" : actionHash;
        statusResourceUri = statusResourceUri == null ? "" : statusResourceUri;
        result = result == null ? Map.of() : Map.copyOf(result);
    }
}

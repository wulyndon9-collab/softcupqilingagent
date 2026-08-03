package com.cup.opsagent.tool.core;

import java.util.Map;
import java.time.Instant;

public record ToolCall(
        String toolName,
        Map<String, Object> arguments,
        String traceId,
        String stepId,
        String actorId,
        String hostId,
        String executionId,
        String toolVersion,
        String actionHash,
        Instant expiresAt,
        String capability
) {
    public ToolCall(String toolName, Map<String, Object> arguments, String traceId, String stepId) {
        this(toolName, arguments, traceId, stepId,
                "internal", "", "", "", "", null, "");
    }
}

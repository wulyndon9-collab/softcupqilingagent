package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.tool.core.ToolExecutionResult;

public record RemoteRestrictedExecutionResponse(
        String hostId,
        String executionId,
        String toolName,
        String toolVersion,
        String actionHash,
        ToolExecutionResult result,
        String evidenceSignature
) {
}

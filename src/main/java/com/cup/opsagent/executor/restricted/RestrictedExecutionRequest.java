package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.tool.core.RiskLevel;

import java.time.Instant;
import java.util.Map;

public record RestrictedExecutionRequest(
        RestrictedOperationId operationId,
        String toolName,
        String toolVersion,
        Map<String, Object> arguments,
        RiskLevel riskLevel,
        String actionHash,
        String hostId,
        String executionId,
        Instant expiresAt,
        String capability,
        long timeoutMs,
        int outputLimitBytes
) {
    public RestrictedExecutionRequest {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        capability = capability == null ? "" : capability;
    }

    public static RestrictedExecutionRequest readOnly(
            RestrictedOperationId operationId,
            String toolName,
            String toolVersion,
            Map<String, Object> arguments,
            String hostId,
            String executionId,
            Instant expiresAt,
            long timeoutMs,
            int outputLimitBytes
    ) {
        Map<String, Object> safeArguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        return new RestrictedExecutionRequest(
                operationId,
                toolName,
                toolVersion,
                safeArguments,
                RiskLevel.LOW,
                ActionHasher.hash(toolName, safeArguments, RiskLevel.LOW),
                hostId,
                executionId,
                expiresAt,
                "",
                timeoutMs,
                outputLimitBytes
        );
    }
}

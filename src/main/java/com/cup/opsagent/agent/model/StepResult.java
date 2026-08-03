package com.cup.opsagent.agent.model;

import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.verifier.VerificationResult;

import java.util.Map;

public record StepResult(
        String stepId,
        String toolName,
        String decision,
        boolean executed,
        ToolExecutionResult executionResult,
        VerificationResult verificationResult,
        String message,
        Map<String, Object> arguments,
        String reason
) {
    public StepResult {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        reason = reason == null ? "" : reason;
    }
}

package com.cup.opsagent.tool.core;

import java.time.Instant;
import java.util.Map;

public record ToolExecutionResult(
        String toolName,
        boolean success,
        String stdout,
        String stderr,
        Integer exitCode,
        long durationMs,
        Instant executedAt,
        ToolExecutionFailureCode failureCode,
        Map<String, Object> structuredOutput,
        boolean truncated,
        boolean redacted,
        String evidenceHash,
        String hostId
) {
    public ToolExecutionResult {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName must not be blank");
        }
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
        if (success && failureCode != null) {
            throw new IllegalArgumentException("failureCode must be null when success is true");
        }
        stdout = stdout == null ? "" : stdout;
        stderr = stderr == null ? "" : stderr;
        executedAt = executedAt == null ? Instant.now() : executedAt;
        structuredOutput = structuredOutput == null ? Map.of() : Map.copyOf(structuredOutput);
        evidenceHash = evidenceHash == null ? "" : evidenceHash;
        hostId = hostId == null ? "" : hostId;
    }

    public ToolExecutionResult(
            String toolName,
            boolean success,
            String stdout,
            String stderr,
            Integer exitCode,
            long durationMs,
            Instant executedAt,
            ToolExecutionFailureCode failureCode
    ) {
        this(toolName, success, stdout, stderr, exitCode, durationMs, executedAt, failureCode,
                Map.of(), stdout != null && stdout.contains("[output truncated]"), false, "", "");
    }

    public ToolExecutionResult(
            String toolName,
            boolean success,
            String stdout,
            String stderr,
            Integer exitCode,
            long durationMs,
            Instant executedAt
    ) {
        this(toolName, success, stdout, stderr, exitCode, durationMs, executedAt, null,
                Map.of(), stdout != null && stdout.contains("[output truncated]"), false, "", "");
    }

    public static ToolExecutionResult skipped(String toolName, String reason) {
        return skipped(toolName, reason, ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED);
    }

    public static ToolExecutionResult skipped(
            String toolName,
            String reason,
            ToolExecutionFailureCode failureCode
    ) {
        return new ToolExecutionResult(
                toolName, false, "", reason, null, 0, Instant.now(), failureCode);
    }
}

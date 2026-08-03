package com.cup.opsagent.tool.os;

import com.cup.opsagent.executor.restricted.RestrictedExecutionRequest;
import com.cup.opsagent.executor.restricted.RestrictedExecutor;
import com.cup.opsagent.executor.restricted.RestrictedOperationId;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.OutputSensitivity;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.RollbackCapability;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.cup.opsagent.tool.core.ToolSchemas;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

abstract class AbstractOsInspectionTool implements OpsTool {

    protected static final String VERSION = "1.0.0";
    protected static final long TIMEOUT_MS = 8_000;
    protected static final int OUTPUT_LIMIT_BYTES = 65_536;

    private final RestrictedExecutor executor;
    private final OperatingSystemCapabilityDetector detector;

    protected AbstractOsInspectionTool(
            RestrictedExecutor executor,
            OperatingSystemCapabilityDetector detector
    ) {
        this.executor = executor;
        this.detector = detector;
    }

    protected ToolDefinition definition(
            String name,
            String title,
            String description,
            Map<String, Object> inputSchema,
            PermissionRequirement permission,
            OutputSensitivity sensitivity
    ) {
        return new ToolDefinition(
                name, VERSION, title, description,
                inputSchema, ToolSchemas.evidenceOutputSchema(), RiskLevel.LOW,
                Set.of(permission), true, false, false, ToolIdempotency.SAFE_RETRY,
                Set.of("linux"), TIMEOUT_MS, OUTPUT_LIMIT_BYTES, "ReadOnlyToolVerifier",
                RollbackCapability.NONE, true, true, sensitivity
        );
    }

    protected ToolExecutionResult executeRestricted(
            ToolCall call,
            ToolDefinition definition,
            RestrictedOperationId operationId
    ) {
        Map<String, Object> operationArguments = new LinkedHashMap<>(
                call.arguments() == null ? Map.of() : call.arguments());
        operationArguments.remove("operation");
        String hostId = detector.capabilities().hostId();
        String executionId = call.executionId() == null || call.executionId().isBlank()
                ? contextExecutionId(call, definition.name()) : call.executionId();
        RestrictedExecutionRequest request = RestrictedExecutionRequest.readOnly(
                operationId,
                definition.name(),
                definition.version(),
                operationArguments,
                hostId,
                executionId,
                Instant.now().plusMillis(definition.timeoutMs() + 5_000),
                definition.timeoutMs(),
                definition.outputLimitBytes()
        );
        return executor.execute(request);
    }

    protected String requiredOperation(ToolCall call) {
        Object operation = call == null || call.arguments() == null ? null : call.arguments().get("operation");
        if (!(operation instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("operation is required");
        }
        return text;
    }

    private String contextExecutionId(ToolCall call, String toolName) {
        String source = String.valueOf(call.traceId()) + "|" + String.valueOf(call.stepId()) + "|" + toolName;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return "context-" + java.util.HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}

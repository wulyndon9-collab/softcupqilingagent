package com.cup.opsagent.tool.os;

import com.cup.opsagent.executor.restricted.RestrictedExecutor;
import com.cup.opsagent.executor.restricted.RestrictedOperationId;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.tool.core.OutputSensitivity;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolSchemas;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class LogInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_logs";
    private static final List<String> OPERATIONS = List.of("SERVICE", "SYSTEM_ERRORS", "BOOT_ERRORS", "KERNEL");

    public LogInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect bounded logs", "Collect time-, line-, and byte-bounded journal evidence without arbitrary expressions.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Log inspection operation", OPERATIONS),
                        "serviceName", ToolSchemas.stringProperty("Validated systemd service name", 128),
                        "minutes", ToolSchemas.integerProperty("Lookback window in minutes", 1, 1_440),
                        "lines", ToolSchemas.integerProperty("Maximum journal records", 1, 500)
                ), List.of("operation")), PermissionRequirement.SERVICE_READ, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "SERVICE" -> RestrictedOperationId.LOG_SERVICE;
            case "SYSTEM_ERRORS" -> RestrictedOperationId.LOG_SYSTEM_ERRORS;
            case "BOOT_ERRORS" -> RestrictedOperationId.LOG_BOOT_ERRORS;
            case "KERNEL" -> RestrictedOperationId.LOG_KERNEL;
            default -> throw new IllegalArgumentException("unsupported log operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

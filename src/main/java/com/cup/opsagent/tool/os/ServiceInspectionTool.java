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
public class ServiceInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_services";
    private static final List<String> OPERATIONS = List.of("STATUS", "FAILED", "DEPENDENCIES", "PROPERTIES");

    public ServiceInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect services", "Collect bounded service state, failure, dependency, and property evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Service inspection operation", OPERATIONS),
                        "serviceName", ToolSchemas.stringProperty("Validated service name", 128)
                ), List.of("operation")), PermissionRequirement.SERVICE_READ, OutputSensitivity.INTERNAL);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "STATUS" -> RestrictedOperationId.SERVICE_STATUS;
            case "FAILED" -> RestrictedOperationId.SERVICE_FAILED;
            case "DEPENDENCIES" -> RestrictedOperationId.SERVICE_DEPENDENCIES;
            case "PROPERTIES" -> RestrictedOperationId.SERVICE_PROPERTIES;
            default -> throw new IllegalArgumentException("unsupported service operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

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
public class ContainerInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_containers";
    private static final List<String> OPERATIONS = List.of("LIST", "HEALTH", "RESOURCES", "IMAGES");

    public ContainerInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect containers",
                "Collect bounded Docker or Podman inventory, unhealthy-container, resource, and image evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Container inspection operation", OPERATIONS)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "LIST" -> RestrictedOperationId.CONTAINER_LIST;
            case "HEALTH" -> RestrictedOperationId.CONTAINER_HEALTH;
            case "RESOURCES" -> RestrictedOperationId.CONTAINER_RESOURCES;
            case "IMAGES" -> RestrictedOperationId.CONTAINER_IMAGES;
            default -> throw new IllegalArgumentException("unsupported container operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

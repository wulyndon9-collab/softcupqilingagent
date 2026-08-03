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
public class ResourceInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_resources";
    private static final List<String> OPERATIONS = List.of("CPU", "MEMORY", "LOAD", "DISK", "INODES", "MOUNTS");

    public ResourceInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect host resources", "Collect bounded CPU, memory, load, disk, inode, and mount evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Resource inspection operation", OPERATIONS)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.INTERNAL);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "CPU" -> RestrictedOperationId.RESOURCE_CPU;
            case "MEMORY" -> RestrictedOperationId.RESOURCE_MEMORY;
            case "LOAD" -> RestrictedOperationId.RESOURCE_LOAD;
            case "DISK" -> RestrictedOperationId.RESOURCE_DISK;
            case "INODES" -> RestrictedOperationId.RESOURCE_INODES;
            case "MOUNTS" -> RestrictedOperationId.RESOURCE_MOUNTS;
            default -> throw new IllegalArgumentException("unsupported resource operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

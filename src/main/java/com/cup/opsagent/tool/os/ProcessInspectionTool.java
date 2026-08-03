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
public class ProcessInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_process";
    private static final List<String> OPERATIONS = List.of("LIST", "DETAIL", "PORT_OWNER", "TREE", "OPEN_FILES");

    public ProcessInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect processes", "Collect bounded process, tree, port owner, and open-file evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Process inspection operation", OPERATIONS),
                        "pid", ToolSchemas.integerProperty("Validated process ID", 1, 4_194_304),
                        "port", ToolSchemas.integerProperty("Validated TCP/UDP port", 1, 65_535)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "LIST" -> RestrictedOperationId.PROCESS_LIST;
            case "DETAIL" -> RestrictedOperationId.PROCESS_DETAIL;
            case "PORT_OWNER" -> RestrictedOperationId.PROCESS_PORT_OWNER;
            case "TREE" -> RestrictedOperationId.PROCESS_TREE;
            case "OPEN_FILES" -> RestrictedOperationId.PROCESS_OPEN_FILES;
            default -> throw new IllegalArgumentException("unsupported process operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

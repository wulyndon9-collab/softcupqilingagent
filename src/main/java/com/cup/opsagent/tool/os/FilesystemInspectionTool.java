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
public class FilesystemInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_filesystem";
    private static final List<String> OPERATIONS = List.of(
            "FILESYSTEMS", "INODES", "MOUNTS", "DIRECTORY_USAGE");
    private static final List<String> SCOPES = List.of("VAR", "OPT", "HOME", "TMP");

    public FilesystemInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect filesystems",
                "Collect bounded filesystem capacity, inode, mount-option, and fixed-scope directory evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Filesystem inspection operation", OPERATIONS),
                        "scope", ToolSchemas.enumProperty("Fixed directory scope for DIRECTORY_USAGE", SCOPES)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "FILESYSTEMS" -> RestrictedOperationId.FILESYSTEM_USAGE;
            case "INODES" -> RestrictedOperationId.FILESYSTEM_INODES;
            case "MOUNTS" -> RestrictedOperationId.FILESYSTEM_MOUNTS;
            case "DIRECTORY_USAGE" -> RestrictedOperationId.FILESYSTEM_DIRECTORY_USAGE;
            default -> throw new IllegalArgumentException("unsupported filesystem operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

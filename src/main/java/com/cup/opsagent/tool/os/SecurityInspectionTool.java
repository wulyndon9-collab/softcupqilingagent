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
public class SecurityInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_security";
    private static final List<String> OPERATIONS = List.of(
            "LOGIN_FAILURES", "SUDO_ACTIVITY", "FIREWALL", "MAC_STATUS");

    public SecurityInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect host security",
                "Collect time- and output-bounded authentication, sudo, firewall, and mandatory-access-control evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Security inspection operation", OPERATIONS),
                        "minutes", ToolSchemas.integerProperty("Authentication lookback window in minutes", 1, 1_440),
                        "lines", ToolSchemas.integerProperty("Maximum authentication records", 1, 500)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "LOGIN_FAILURES" -> RestrictedOperationId.SECURITY_LOGIN_FAILURES;
            case "SUDO_ACTIVITY" -> RestrictedOperationId.SECURITY_SUDO_ACTIVITY;
            case "FIREWALL" -> RestrictedOperationId.SECURITY_FIREWALL;
            case "MAC_STATUS" -> RestrictedOperationId.SECURITY_MAC_STATUS;
            default -> throw new IllegalArgumentException("unsupported security operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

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
public class NetworkInspectionTool extends AbstractOsInspectionTool {
    public static final String NAME = "inspect_network";
    private static final List<String> OPERATIONS = List.of("LISTENING", "CONNECTIONS", "SOCKET_OWNER", "INTERFACES", "ROUTES", "DNS");

    public NetworkInspectionTool(RestrictedExecutor executor, OperatingSystemCapabilityDetector detector) {
        super(executor, detector);
    }

    @Override
    public ToolDefinition definition() {
        return definition(NAME, "Inspect network", "Collect bounded listening socket, connection, interface, route, and DNS evidence.",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Network inspection operation", OPERATIONS),
                        "port", ToolSchemas.integerProperty("Validated TCP/UDP port", 1, 65_535),
                        "interfaceName", ToolSchemas.stringProperty("Validated interface name", 32)
                ), List.of("operation")), PermissionRequirement.READ_ONLY_OS, OutputSensitivity.SENSITIVE);
    }

    @Override
    public ToolExecutionResult execute(ToolCall call) {
        RestrictedOperationId operation = switch (requiredOperation(call)) {
            case "LISTENING" -> RestrictedOperationId.NETWORK_LISTENING;
            case "CONNECTIONS" -> RestrictedOperationId.NETWORK_CONNECTIONS;
            case "SOCKET_OWNER" -> RestrictedOperationId.NETWORK_SOCKET_OWNER;
            case "INTERFACES" -> RestrictedOperationId.NETWORK_INTERFACES;
            case "ROUTES" -> RestrictedOperationId.NETWORK_ROUTES;
            case "DNS" -> RestrictedOperationId.NETWORK_DNS;
            default -> throw new IllegalArgumentException("unsupported network operation");
        };
        return executeRestricted(call, definition(), operation);
    }
}

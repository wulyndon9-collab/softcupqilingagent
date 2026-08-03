package com.cup.opsagent.mcp;

import io.modelcontextprotocol.server.McpNotificationHandler;
import io.modelcontextprotocol.server.McpRequestHandler;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Component
@Profile({"mcp-http", "mcp-stdio"})
public class McpServerProtocolFactory {

    public static final String CANCELLATION_NOTIFICATION = "notifications/cancelled";
    public static final String CURRENT_PROTOCOL_VERSION = "2025-11-25";
    private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS = Set.of(
            CURRENT_PROTOCOL_VERSION, "2025-06-18", "2025-03-26");

    private final McpProtocolAdapter adapter;

    public McpServerProtocolFactory(McpProtocolAdapter adapter) {
        this.adapter = adapter;
    }

    public Mono<McpSchema.InitializeResult> initialize(McpSchema.InitializeRequest request) {
        if (request == null || !SUPPORTED_PROTOCOL_VERSIONS.contains(request.protocolVersion())) {
            return Mono.error(new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(
                    -32602, "Unsupported MCP protocol version")));
        }
        McpSchema.ServerCapabilities capabilities = McpSchema.ServerCapabilities.builder()
                .tools(false)
                .resources(false, false)
                .build();
        McpSchema.Implementation implementation = new McpSchema.Implementation(
                "qilingos-safeops-mcp", "QilingOS SafeOps MCP", "1.0.0");
        return Mono.just(new McpSchema.InitializeResult(
                request.protocolVersion(), capabilities, implementation,
                "Bounded OS context collection and approval-gated operations. Server policy is authoritative.",
                Map.of("safeops/schemaVersion", "1.0")));
    }

    public Map<String, McpRequestHandler<?>> requestHandlers() {
        Map<String, McpRequestHandler<?>> handlers = new LinkedHashMap<>();
        McpRequestHandler<Object> ping = adapter::ping;
        McpRequestHandler<McpSchema.ListToolsResult> listTools = adapter::listTools;
        McpRequestHandler<McpSchema.CallToolResult> callTool = adapter::callTool;
        McpRequestHandler<McpSchema.ListResourcesResult> listResources = adapter::listResources;
        McpRequestHandler<McpSchema.ReadResourceResult> readResource = adapter::readResource;
        handlers.put(McpSchema.METHOD_PING, ping);
        handlers.put(McpSchema.METHOD_TOOLS_LIST, listTools);
        handlers.put(McpSchema.METHOD_TOOLS_CALL, callTool);
        handlers.put(McpSchema.METHOD_RESOURCES_LIST, listResources);
        handlers.put(McpSchema.METHOD_RESOURCES_READ, readResource);
        return Map.copyOf(handlers);
    }

    public Map<String, McpNotificationHandler> notificationHandlers() {
        return Map.of(
                McpSchema.METHOD_NOTIFICATION_INITIALIZED, adapter::initialized,
                CANCELLATION_NOTIFICATION, adapter::cancelled
        );
    }
}

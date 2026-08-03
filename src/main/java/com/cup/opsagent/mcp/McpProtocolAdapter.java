package com.cup.opsagent.mcp;

import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditTrace;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@Profile({"mcp-http", "mcp-stdio"})
public class McpProtocolAdapter {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private final McpToolApplicationService tools;
    private final McpResourceApplicationService resources;
    private final McpSessionRegistry sessions;
    private final AuditLogService audit;
    private final ObjectMapper objectMapper;
    private final McpProperties properties;
    private final McpLocalIdentityProvider localIdentityProvider;

    public McpProtocolAdapter(
            McpToolApplicationService tools,
            McpResourceApplicationService resources,
            McpSessionRegistry sessions,
            AuditLogService audit,
            ObjectMapper objectMapper,
            McpProperties properties,
            ObjectProvider<McpLocalIdentityProvider> localIdentityProvider
    ) {
        this.tools = tools;
        this.resources = resources;
        this.sessions = sessions;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.localIdentityProvider = localIdentityProvider.getIfAvailable();
    }

    public Mono<Object> ping(McpAsyncServerExchange exchange, Object ignored) {
        return bounded(exchange, () -> Map.of());
    }

    public Mono<McpSchema.ListToolsResult> listTools(McpAsyncServerExchange exchange, Object params) {
        return bounded(exchange, () -> {
            rejectCursor(params);
            McpIdentity identity = identity(exchange);
            List<McpSchema.Tool> visible = tools.listTools(identity, exchange.sessionId()).stream()
                    .map(this::tool)
                    .toList();
            return new McpSchema.ListToolsResult(visible, null, Map.of("safeops/schemaVersion", "1.0"));
        });
    }

    public Mono<McpSchema.CallToolResult> callTool(McpAsyncServerExchange exchange, Object params) {
        return bounded(exchange, () -> {
            McpSchema.CallToolRequest request = objectMapper.convertValue(params, McpSchema.CallToolRequest.class);
            if (request == null || request.name() == null || request.name().isBlank()) {
                throw invalidParams();
            }
            String idempotencyKey = stringMeta(request.meta(), "safeops/idempotencyKey");
            McpIdentity identity = identity(exchange);
            ToolDefinition definition = tools.visibleDefinition(identity, request.name());
            McpToolCallOutcome outcome = tools.call(identity, exchange.sessionId(), request.name(),
                    request.arguments(), idempotencyKey);
            Map<String, Object> envelope = objectMapper.convertValue(outcome, MAP);
            Map<String, Object> structured = structuredContent(definition, outcome);
            String json = boundedJson(envelope);
            boolean error = "DENIED".equals(outcome.status()) || "FAILED".equals(outcome.status())
                    || "REJECTED".equals(outcome.status());
            return new McpSchema.CallToolResult(
                    List.of(new McpSchema.TextContent(json)), error, structured,
                    outcomeMeta(outcome));
        });
    }

    public Mono<McpSchema.ListResourcesResult> listResources(McpAsyncServerExchange exchange, Object params) {
        return bounded(exchange, () -> {
            rejectCursor(params);
            List<McpSchema.Resource> visible = resources.list(identity(exchange), exchange.sessionId()).stream()
                    .map(resource -> McpSchema.Resource.builder(resource.uri(), resource.name())
                            .title(resource.title()).description(resource.description())
                            .mimeType("application/json").build())
                    .toList();
            return new McpSchema.ListResourcesResult(visible, null, Map.of("safeops/schemaVersion", "1.0"));
        });
    }

    public Mono<McpSchema.ReadResourceResult> readResource(McpAsyncServerExchange exchange, Object params) {
        return bounded(exchange, () -> {
            McpSchema.ReadResourceRequest request = objectMapper.convertValue(params, McpSchema.ReadResourceRequest.class);
            if (request == null || request.uri() == null || request.uri().isBlank()) {
                throw invalidParams();
            }
            McpResourceDocument document = resources.read(identity(exchange), exchange.sessionId(), request.uri());
            String json = boundedText(document.json());
            return new McpSchema.ReadResourceResult(List.of(
                    new McpSchema.TextResourceContents(document.uri(), "application/json", json)), Map.of());
        });
    }

    public Mono<Void> initialized(McpAsyncServerExchange exchange, Object ignored) {
        return Mono.fromRunnable(() -> {
                    McpIdentity identity = identity(exchange);
                    sessions.bindOrValidate(exchange.sessionId(), identity);
        AuditTrace trace = audit.startTrace("MCP initialized");
                    audit.append(trace.getTraceId(), AuditEvent.success(trace.getTraceId(),
                            AuditEventType.MCP_SESSION_INITIALIZED, Map.of(
                                    "actorId", identity.actor().actorId(), "sessionRef", hash(exchange.sessionId()),
                                    "transport", identity.transport(), "requestId", identity.requestId())));
                    audit.finish(trace.getTraceId(), "SUCCESS", "MCP session initialized");
                })
                .subscribeOn(Schedulers.boundedElastic()).then();
    }

    public Mono<Void> cancelled(McpAsyncServerExchange exchange, Object params) {
        return Mono.fromRunnable(() -> {
                    McpIdentity identity = identity(exchange);
                    sessions.bindOrValidate(exchange.sessionId(), identity);
        AuditTrace trace = audit.startTrace("MCP request cancellation");
                    audit.append(trace.getTraceId(), AuditEvent.success(trace.getTraceId(),
                            AuditEventType.MCP_REQUEST_CANCELLED, Map.of(
                                    "actorId", identity.actor().actorId(), "sessionRef", hash(exchange.sessionId()))));
                    audit.finish(trace.getTraceId(), "CANCELLED", "MCP client cancellation notification received");
                })
                .subscribeOn(Schedulers.boundedElastic()).then();
    }

    public Mono<Void> closed(String sessionId) {
        return Mono.fromRunnable(() -> sessions.closeByTransport(sessionId).ifPresent(identity -> {
        AuditTrace trace = audit.startTrace("MCP session closed");
            audit.append(trace.getTraceId(), AuditEvent.success(trace.getTraceId(), AuditEventType.MCP_SESSION_CLOSED,
                    Map.of("actorId", identity.actor().actorId(), "sessionRef", hash(sessionId),
                            "transport", identity.transport())));
            audit.finish(trace.getTraceId(), "CLOSED", "MCP session closed");
        })).subscribeOn(Schedulers.boundedElastic()).then();
    }

    private McpSchema.Tool tool(ToolDefinition definition) {
        McpSchema.ToolAnnotations annotations = new McpSchema.ToolAnnotations(
                definition.title(), definition.readOnly(), definition.destructive(),
                definition.idempotencyClass() != ToolIdempotency.NON_IDEMPOTENT, false, false);
        Map<String, Object> meta = Map.of(
                "safeops/toolVersion", definition.version(),
                "safeops/riskLevel", definition.riskLevel().name(),
                "safeops/requiresApproval", definition.requiresApproval(),
                "safeops/outputSensitivity", definition.outputSensitivity().name(),
                "safeops/supportedOperatingSystems", definition.supportedOperatingSystems());
        return McpSchema.Tool.builder(definition.name(), definition.inputSchema())
                .title(definition.title()).description(definition.description())
                .outputSchema(definition.outputSchema()).annotations(annotations).meta(meta).build();
    }

    private Map<String, Object> structuredContent(ToolDefinition definition, McpToolCallOutcome outcome) {
        if (!"COMPLETED".equals(outcome.status())) {
            return null;
        }
        Object propertiesValue = definition.outputSchema().get("properties");
        if (!(propertiesValue instanceof Map<?, ?> properties)) {
            throw new IllegalStateException("MCP tool output schema has no properties");
        }
        Map<String, Object> structured = new LinkedHashMap<>();
        for (Object property : properties.keySet()) {
            String name = String.valueOf(property);
            if (outcome.result().containsKey(name)) {
                structured.put(name, outcome.result().get(name));
            }
        }
        return structured;
    }

    private Map<String, Object> outcomeMeta(McpToolCallOutcome outcome) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("safeops/status", outcome.status());
        meta.put("safeops/traceId", outcome.traceId());
        putIfPresent(meta, "safeops/approvalId", outcome.approvalId());
        putIfPresent(meta, "safeops/executionId", outcome.executionId());
        putIfPresent(meta, "safeops/actionHash", outcome.actionHash());
        putIfPresent(meta, "safeops/statusResourceUri", outcome.statusResourceUri());
        if (outcome.expiresAt() != null) {
            meta.put("safeops/expiresAt", outcome.expiresAt().toString());
        }
        return Map.copyOf(meta);
    }

    private void putIfPresent(Map<String, Object> target, String key, String value) {
        if (value != null && !value.isBlank()) {
            target.put(key, value);
        }
    }

    private <T> Mono<T> bounded(McpAsyncServerExchange exchange, java.util.concurrent.Callable<T> action) {
        return Mono.fromCallable(() -> sessions.withPermit(exchange.sessionId(), identity(exchange), () -> {
                    try {
                        return action.call();
                    } catch (McpError exception) {
                        throw exception;
                    } catch (McpAccessDeniedException exception) {
                        throw unavailable();
                    } catch (IllegalArgumentException exception) {
                        throw invalidParams();
                    } catch (Exception exception) {
                        throw new IllegalStateException("MCP application operation failed", exception);
                    }
                }))
                .subscribeOn(Schedulers.boundedElastic())
                .timeout(properties.getRequestTimeout())
                .onErrorMap(throwable -> {
                    Throwable root = rootCause(throwable);
                    McpError error = root instanceof McpError mcpError ? mcpError : internalError();
                    auditProtocolError(exchange, root);
                    return error;
                });
    }

    private void auditProtocolError(McpAsyncServerExchange exchange, Throwable failure) {
        try {
            McpIdentity identity = identity(exchange);
        AuditTrace trace = audit.startTrace("MCP protocol error");
            audit.append(trace.getTraceId(), AuditEvent.failure(trace.getTraceId(), AuditEventType.MCP_PROTOCOL_ERROR,
                    Map.of("actorId", identity.actor().actorId(), "requestId", identity.requestId(),
                            "sessionRef", hash(exchange.sessionId()),
                            "errorType", failure == null ? "unknown" : failure.getClass().getSimpleName()),
                    "MCP request failed"));
            audit.finish(trace.getTraceId(), "FAILED", "MCP protocol request failed");
        } catch (RuntimeException ignored) {
            // Protocol error reporting must never replace the original fail-closed response.
        }
    }

    private Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current == null ? throwable : current;
    }

    private McpIdentity identity(McpAsyncServerExchange exchange) {
        McpIdentity identity = McpTransportContexts.identityOrNull(exchange.transportContext());
        if (identity != null) {
            return identity;
        }
        if (localIdentityProvider != null) {
            return localIdentityProvider.identity();
        }
        throw unavailable();
    }

    private void rejectCursor(Object params) {
        if (params instanceof Map<?, ?> map && map.get("cursor") != null) {
            throw invalidParams();
        }
    }

    private String stringMeta(Map<String, Object> meta, String key) {
        Object value = meta == null ? null : meta.get(key);
        if (value == null) {
            return "";
        }
        if (!(value instanceof String string)) {
            throw invalidParams();
        }
        return string;
    }

    private String boundedJson(Object value) {
        try {
            return boundedText(objectMapper.writeValueAsString(value));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw internalError();
        }
    }

    private String boundedText(String value) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > properties.getMaxResponseBytes()) {
            throw new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(-32002, "MCP response limit exceeded"));
        }
        return value;
    }

    private McpError unavailable() {
        return new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(-32001, "MCP capability is unavailable"));
    }

    private McpError invalidParams() {
        return new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(-32602, "Invalid MCP parameters"));
    }

    private McpError internalError() {
        return new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(-32603, "MCP operation failed"));
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}

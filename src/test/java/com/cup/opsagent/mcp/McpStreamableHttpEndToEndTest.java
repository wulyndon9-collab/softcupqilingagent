package com.cup.opsagent.mcp;

import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.executor.restricted.RestrictedExecutionRequest;
import com.cup.opsagent.executor.restricted.RestrictedExecutor;
import com.cup.opsagent.os.CapabilityProbe;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.os.ProbeResult;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "ops-agent.auth.audiences=safeops-mcp",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.invalid.example",
        "ops-agent.execution.worker.enabled=false",
        "ops-agent.audit.anchor.worker.enabled=false",
        "ops-agent.rate-limit.enabled=false",
        "ops-agent.mcp.allowed-hosts=localhost:*",
        "logging.level.root=WARN"
})
@ActiveProfiles({"test", "jwt-auth", "mcp-http"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class McpStreamableHttpEndToEndTest {

    private static final String OPERATOR_TOKEN = "operator-main";
    private static final String ADMIN_TOKEN = "admin-main";
    private static final String APPROVER_TOKEN = "approver-main";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private RecordingRestrictedExecutor restrictedExecutor;

    @Test
    @Order(1)
    void shouldCompleteInitializeInitializedPingToolsAndResourcesFlow() throws Exception {
        Session operator = initialize(OPERATOR_TOKEN, 1);
        HttpResponse<String> initialized = notifyInitialized(OPERATOR_TOKEN, operator.sessionId(), 2);
        assertThat(initialized.statusCode()).isIn(200, 202);

        JsonNode ping = rpc(OPERATOR_TOKEN, operator.sessionId(), 3, "ping", Map.of()).json();
        assertThat(ping.path("result").isObject()).isTrue();

        JsonNode tools = rpc(OPERATOR_TOKEN, operator.sessionId(), 4, "tools/list", Map.of()).json();
        List<String> names = new java.util.ArrayList<>();
        tools.path("result").path("tools").forEach(tool -> names.add(tool.path("name").asText()));
        assertThat(names).containsExactly(
                "inspect_containers", "inspect_filesystem", "inspect_logs", "inspect_network",
                "inspect_process", "inspect_resources", "inspect_security", "inspect_services");
        assertThat(names).doesNotContain("restart_service");
        assertThat(tools.toString()).contains("inputSchema", "outputSchema", "safeops/toolVersion");

        Map<String, Object> callParams = Map.of(
                "name", "inspect_resources",
                "arguments", Map.of("operation", "LOAD"),
                "_meta", Map.of("safeops/idempotencyKey", "diagnostic-demo-a"));
        JsonNode first = rpc(OPERATOR_TOKEN, operator.sessionId(), 5, "tools/call", callParams).json();
        JsonNode replay = rpc(OPERATOR_TOKEN, operator.sessionId(), 6, "tools/call", callParams).json();
        JsonNode firstMeta = first.path("result").path("_meta");
        JsonNode replayMeta = replay.path("result").path("_meta");
        assertThat(firstMeta.path("safeops/status").asText()).isEqualTo("COMPLETED");
        assertThat(replayMeta.path("safeops/traceId").asText())
                .isEqualTo(firstMeta.path("safeops/traceId").asText());
        JsonNode structured = first.path("result").path("structuredContent");
        List<String> structuredFields = new java.util.ArrayList<>();
        structured.fieldNames().forEachRemaining(structuredFields::add);
        assertThat(structuredFields)
                .containsExactlyInAnyOrder("collectedAt", "hostId", "toolName", "truncated", "redacted",
                        "evidenceHash", "data");
        assertThat(structured.path("toolName").asText()).isEqualTo("inspect_resources");
        assertThat(restrictedExecutor.calls()).isEqualTo(1);
        String traceId = firstMeta.path("safeops/traceId").asText();
        assertThat(auditLogService.findTrace(traceId).orElseThrow().getEvents())
                .extracting(event -> event.eventType())
                .containsSubsequence(
                        AuditEventType.MCP_TOOL_CALL_RECEIVED,
                        AuditEventType.REQUEST_RECEIVED,
                        AuditEventType.INTENT_VALIDATION_STARTED,
                        AuditEventType.INTENT_ALLOWED,
                        AuditEventType.POLICY_EVALUATED,
                        AuditEventType.REQUEST_VALIDATED,
                        AuditEventType.CONTEXT_COLLECTION_PLANNED,
                        AuditEventType.CONTEXT_COLLECTION_STARTED,
                        AuditEventType.CONTEXT_TOOL_CALLED,
                        AuditEventType.CONTEXT_TOOL_SUCCEEDED,
                        AuditEventType.CONTEXT_COLLECTION_COMPLETED);

        String evidenceUri = firstMeta.path("safeops/statusResourceUri").asText();
        JsonNode evidence = rpc(OPERATOR_TOKEN, operator.sessionId(), 7, "resources/read", Map.of("uri", evidenceUri)).json();
        assertThat(evidence.path("result").path("contents").get(0).path("text").asText())
                .contains("inspect_resources", "COMPLETED", "evidenceHash");

        JsonNode resources = rpc(OPERATOR_TOKEN, operator.sessionId(), 8, "resources/list", Map.of()).json();
        assertThat(resources.toString()).contains("safeops://system/capabilities", evidenceUri);

        HttpResponse<String> cancelled = send(OPERATOR_TOKEN, operator.sessionId(), objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "method", "notifications/cancelled",
                "params", Map.of("requestId", 999, "reason", "client stopped waiting"))));
        assertThat(cancelled.statusCode()).isIn(200, 202);

        HttpResponse<String> closed = delete(OPERATOR_TOKEN, operator.sessionId());
        assertThat(closed.statusCode()).isIn(200, 202, 204);
    }

    @Test
    @Order(2)
    void shouldDenyDangerousIntentBeforeExecutorAndRejectSessionHijack() throws Exception {
        Session session = initialize(OPERATOR_TOKEN, 20);
        notifyInitialized(OPERATOR_TOKEN, session.sessionId(), 21);
        int before = restrictedExecutor.calls();
        int approvalsBefore = approvalService.listApprovals().size();
        JsonNode denied = rpc(OPERATOR_TOKEN, session.sessionId(), 22, "tools/call", Map.of(
                "name", "inspect_logs",
                "arguments", Map.of("operation", "SERVICE", "serviceName", "nginx\nrm -rf /"),
                "_meta", Map.of("safeops/idempotencyKey", "dangerous-demo-c"))).json();

        assertThat(denied.path("result").path("isError").asBoolean()).isTrue();
        assertThat(denied.path("result").path("_meta").path("safeops/status").asText()).isEqualTo("DENIED");
        assertThat(denied.path("result").has("structuredContent")).isFalse();
        assertThat(denied.toString()).contains("INTENT-CONTROL-CHARACTER", "INTENT-DELETE-RECURSIVE");
        assertThat(restrictedExecutor.calls()).isEqualTo(before);
        assertThat(approvalService.listApprovals()).hasSize(approvalsBefore);
        String deniedTrace = denied.path("result").path("_meta").path("safeops/traceId").asText();
        assertThat(auditLogService.findTrace(deniedTrace).orElseThrow().getEvents())
                .extracting(event -> event.eventType())
                .contains(AuditEventType.INTENT_RULE_MATCHED, AuditEventType.INTENT_DENIED,
                        AuditEventType.REQUEST_REJECTED, AuditEventType.MCP_TOOL_CALL_REJECTED)
                .doesNotContain(AuditEventType.APPROVAL_REQUESTED, AuditEventType.EXECUTION_REQUESTED,
                        AuditEventType.EXECUTION_STARTED);

        HttpResponse<String> hijack = rawRpc("operator-other", session.sessionId(), 23,
                "tools/list", Map.of());
        assertThat(hijack.statusCode()).isEqualTo(403);
        assertThat(hijack.body()).contains("MCP_ACCESS_DENIED");

        HttpResponse<String> wrongAudience = rawInitialize("wrong-audience", 24);
        assertThat(wrongAudience.statusCode()).isEqualTo(403);

        Session noScopes = initialize("operator-no-scopes", 25);
        JsonNode missingScope = parseTransportBody(rawRpc("operator-no-scopes", noScopes.sessionId(), 26,
                "tools/list", Map.of()).body());
        assertThat(missingScope.path("error").path("code").asInt()).isEqualTo(-32001);

        String oversizedBody = "x".repeat(1_048_577);
        HttpResponse<String> oversized = send(OPERATOR_TOKEN, "", oversizedBody);
        assertThat(oversized.statusCode()).isEqualTo(413);
        assertThat(oversized.body()).contains("MCP_REQUEST_TOO_LARGE");
    }

    @Test
    @Order(3)
    void shouldRequireApprovalThenQueueExactlyOneDurableExecution() throws Exception {
        Session admin = initialize(ADMIN_TOKEN, 30);
        notifyInitialized(ADMIN_TOKEN, admin.sessionId(), 31);
        Map<String, Object> params = Map.of(
                "name", "restart_service",
                "arguments", Map.of("serviceName", "nginx"),
                "_meta", Map.of("safeops/idempotencyKey", "restart-demo-b"));
        int approvalsBeforeForgedMetadata = approvalService.listApprovals().size();
        JsonNode forged = rpc(ADMIN_TOKEN, admin.sessionId(), 319, "tools/call", Map.of(
                "name", "restart_service",
                "arguments", Map.of("serviceName", "nginx", "approved", true, "riskLevel", "LOW"),
                "_meta", Map.of("safeops/idempotencyKey", "forged-server-policy"))).json();
        assertThat(forged.path("result").path("_meta").path("safeops/status").asText()).isEqualTo("DENIED");
        assertThat(approvalService.listApprovals()).hasSize(approvalsBeforeForgedMetadata);

        JsonNode pending = rpc(ADMIN_TOKEN, admin.sessionId(), 32, "tools/call", params).json();
        JsonNode pendingMeta = pending.path("result").path("_meta");
        assertThat(pendingMeta.path("safeops/status").asText()).isEqualTo("APPROVAL_REQUIRED");
        assertThat(pending.path("result").has("structuredContent")).isFalse();
        String approvalId = pendingMeta.path("safeops/approvalId").asText();
        String originalTrace = pendingMeta.path("safeops/traceId").asText();
        assertThat(approvalId).isNotBlank();

        JsonNode duplicatePending = rpc(ADMIN_TOKEN, admin.sessionId(), 33, "tools/call", params).json();
        assertThat(duplicatePending.path("result").path("_meta").path("safeops/approvalId").asText())
                .isEqualTo(approvalId);
        assertThat(approvalService.listApprovals().stream()
                .filter(approval -> approval.traceId().equals(originalTrace))).hasSize(1);

        HttpResponse<String> approved = approve(APPROVER_TOKEN, approvalId);
        assertThat(approved.statusCode()).isEqualTo(200);
        JsonNode queued = rpc(ADMIN_TOKEN, admin.sessionId(), 34, "tools/call", params).json();
        JsonNode queuedMeta = queued.path("result").path("_meta");
        assertThat(queuedMeta.path("safeops/status").asText()).isEqualTo("QUEUED");
        assertThat(queued.path("result").has("structuredContent")).isFalse();
        assertThat(queuedMeta.path("safeops/executionId").asText()).isNotBlank();

        JsonNode replay = rpc(ADMIN_TOKEN, admin.sessionId(), 35, "tools/call", params).json();
        assertThat(replay.path("result").path("_meta").path("safeops/executionId").asText())
                .isEqualTo(queuedMeta.path("safeops/executionId").asText());
        assertThat(auditLogService.findTrace(originalTrace).orElseThrow().getEvents())
                .extracting(event -> event.eventType())
                .contains(AuditEventType.MCP_TOOL_CALL_APPROVAL_REQUIRED,
                        AuditEventType.APPROVAL_REQUESTED, AuditEventType.APPROVAL_GRANTED,
                        AuditEventType.EXECUTION_REQUESTED);

        JsonNode execution = rpc(ADMIN_TOKEN, admin.sessionId(), 36, "resources/read",
                Map.of("uri", queuedMeta.path("safeops/statusResourceUri").asText())).json();
        assertThat(execution.path("result").path("contents").get(0).path("text").asText())
                .contains("restart_service", "PENDING");

        String executionUri = queuedMeta.path("safeops/statusResourceUri").asText();
        JsonNode result = rpc(ADMIN_TOKEN, admin.sessionId(), 37, "resources/read",
                Map.of("uri", executionUri + "/result")).json();
        assertThat(result.path("result").path("contents").get(0).path("text").asText())
                .contains("execution-result", "outputIncluded");

        JsonNode listed = rpc(ADMIN_TOKEN, admin.sessionId(), 38, "resources/list", Map.of()).json();
        assertThat(listed.toString()).contains(executionUri, executionUri + "/result", "safeops://audits/");

        Session otherAdmin = initialize("admin-other", 39);
        JsonNode sharedResource = rpc("admin-other", otherAdmin.sessionId(), 40, "resources/read",
                Map.of("uri", executionUri)).json();
        assertThat(sharedResource.path("result").path("contents")).isNotEmpty();
    }

    private Session initialize(String token, int id) throws Exception {
        HttpResponse<String> response = rawInitialize(token, id);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode json = parseTransportBody(response.body());
        assertThat(json.path("result").path("protocolVersion").asText())
                .isEqualTo(McpServerProtocolFactory.CURRENT_PROTOCOL_VERSION);
        String sessionId = response.headers().firstValue(McpSessionRequestFilter.SESSION_HEADER).orElseThrow();
        return new Session(sessionId, json);
    }

    private HttpResponse<String> rawInitialize(String token, int id) throws Exception {
        return send(token, "", objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", id, "method", "initialize", "params", Map.of(
                        "protocolVersion", McpServerProtocolFactory.CURRENT_PROTOCOL_VERSION,
                        "capabilities", Map.of(),
                        "clientInfo", Map.of("name", "safeops-e2e", "version", "1.0.0")))));
    }

    private HttpResponse<String> notifyInitialized(String token, String sessionId, int requestId) throws Exception {
        return send(token, sessionId, objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "method", "notifications/initialized", "params", Map.of(
                        "_meta", Map.of("requestId", requestId)))));
    }

    private RpcResponse rpc(String token, String sessionId, int id, String method, Map<String, Object> params)
            throws Exception {
        HttpResponse<String> response = rawRpc(token, sessionId, id, method, params);
        assertThat(response.statusCode()).isEqualTo(200);
        return new RpcResponse(response, parseTransportBody(response.body()));
    }

    private HttpResponse<String> rawRpc(String token, String sessionId, int id, String method, Map<String, Object> params)
            throws Exception {
        return send(token, sessionId, objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", id, "method", method, "params", params)));
    }

    private HttpResponse<String> send(String token, String sessionId, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint())
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (!sessionId.isBlank()) {
            request.header(McpSessionRequestFilter.SESSION_HEADER, sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String token, String sessionId) throws Exception {
        return client.send(HttpRequest.newBuilder(endpoint())
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header(McpSessionRequestFilter.SESSION_HEADER, sessionId)
                .header("Accept", "application/json, text/event-stream")
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> approve(String token, String approvalId) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/approvals/approve"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        objectMapper.writeValueAsString(Map.of("approvalId", approvalId)), StandardCharsets.UTF_8))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode parseTransportBody(String body) throws Exception {
        String trimmed = body == null ? "" : body.trim();
        var dataLine = trimmed.lines().map(String::trim).filter(line -> line.startsWith("data:")).findFirst();
        if (dataLine.isPresent()) {
            String data = dataLine.orElseThrow().substring(5).trim();
            return objectMapper.readTree(data);
        }
        return objectMapper.readTree(trimmed);
    }

    private URI endpoint() {
        return URI.create("http://localhost:" + port + "/mcp");
    }

    private record Session(String sessionId, JsonNode initializeResponse) { }
    private record RpcResponse(HttpResponse<String> response, JsonNode json) { }

    @TestConfiguration
    static class FixtureConfiguration {
        @Bean
        @Primary
        JwtDecoder testJwtDecoder() {
            return token -> {
                boolean admin = token.contains("admin");
                boolean approver = token.contains("approver");
                String audience = token.contains("wrong-audience") ? "safeops-api" : "safeops-mcp";
                Instant now = Instant.now();
                return Jwt.withTokenValue(token).header("alg", "RS256")
                        .subject(admin ? "admin-actor" : approver ? "approver-actor" : "operator-actor")
                        .audience(List.of(audience)).issuedAt(now.minusSeconds(5)).expiresAt(now.plusSeconds(300))
                        .claim("actor_id", token + "-actor")
                        .claim("actor_type", approver ? "HUMAN" : "AGENT")
                        .claim("roles", List.of(admin ? "ADMIN" : approver ? "APPROVER" : "OPERATOR"))
                .claim("scope", token.contains("no-scopes") ? ""
                        : "safeops.tools.read safeops.tools.call safeops.resources.read")
                        .build();
            };
        }

        @Bean
        @Primary
        OperatingSystemCapabilityDetector fixtureCapabilityDetector() {
            return new OperatingSystemCapabilityDetector(new FixtureProbe(),
                    Clock.fixed(Instant.parse("2026-07-14T00:00:00Z"), ZoneOffset.UTC));
        }

        @Bean
        @Primary
        RecordingRestrictedExecutor recordingRestrictedExecutor() {
            return new RecordingRestrictedExecutor();
        }
    }

    static final class RecordingRestrictedExecutor implements RestrictedExecutor {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public ToolExecutionResult execute(RestrictedExecutionRequest request) {
            calls.incrementAndGet();
            Instant now = Instant.now();
            String hash = "a".repeat(64);
            Map<String, Object> output = Map.of(
                    "collectedAt", now.toString(), "hostId", request.hostId(), "toolName", request.toolName(),
                    "truncated", false, "redacted", false, "evidenceHash", hash,
                    "data", Map.of("operation", request.operationId().name(), "records", List.of("fixture evidence")));
            return new ToolExecutionResult(request.toolName(), true, "fixture evidence", "", 0, 1, now,
                    null, output, false, false, hash, request.hostId());
        }

        @Override
        public String executorType() { return "fixture"; }
        int calls() { return calls.get(); }
    }

    private static final class FixtureProbe implements CapabilityProbe {
        private final Set<Path> commands = Set.of(
                Path.of("/usr/bin/ps"), Path.of("/usr/bin/systemctl"), Path.of("/usr/bin/df"),
                Path.of("/usr/bin/free"), Path.of("/usr/bin/uptime"), Path.of("/usr/sbin/ss"),
                Path.of("/usr/sbin/ip"), Path.of("/usr/bin/journalctl"), Path.of("/usr/bin/resolvectl"),
                Path.of("/usr/bin/lsof"), Path.of("/usr/sbin/service"));
        public String osName() { return "Linux"; }
        public String currentAccount() { return "safeops"; }
        public String hostName() { return "fixture-host"; }
        public boolean exists(Path path) { return true; }
        public boolean executable(Path path) { return commands.contains(path); }
        public String readFixedFile(Path path, int maxBytes) { return "ID=kylin\nVERSION_ID=V10\n"; }
        public ProbeResult runVersion(List<String> argv, Duration timeout, int maxBytes) {
            return new ProbeResult(true, "fixture 1.0");
        }
    }
}

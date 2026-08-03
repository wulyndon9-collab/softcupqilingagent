package com.cup.opsagent.mcp;

import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditTrace;
import com.cup.opsagent.auth.Permission;
import com.cup.opsagent.execution.ExecutionCoordinator;
import com.cup.opsagent.execution.ExecutionRecord;
import com.cup.opsagent.os.CommandCapability;
import com.cup.opsagent.os.OperatingSystemCapabilities;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Profile({"mcp-http", "mcp-stdio"})
public class McpResourceApplicationService {

    public static final String RESOURCES_READ_SCOPE = "safeops.resources.read";
    private static final Pattern APPROVAL_URI = Pattern.compile("^safeops://approvals/([A-Za-z0-9._:-]{1,255})$");
    private static final Pattern EXECUTION_URI = Pattern.compile("^safeops://executions/([A-Za-z0-9._:-]{1,255})$");
    private static final Pattern EXECUTION_RESULT_URI = Pattern.compile(
            "^safeops://executions/([A-Za-z0-9._:-]{1,255})/result$");
    private static final Pattern AUDIT_URI = Pattern.compile("^safeops://audits/([A-Za-z0-9._:-]{1,255})$");
    private static final Pattern TRACE_URI = Pattern.compile("^safeops://traces/([A-Za-z0-9._:-]{1,255})$");
    private static final Pattern EVIDENCE_URI = Pattern.compile(
            "^safeops://contexts/([A-Za-z0-9._:-]{1,255})/evidence$");
    private static final String CAPABILITIES_URI = "safeops://system/capabilities";

    private final ApprovalService approvals;
    private final ExecutionCoordinator executions;
    private final AuditLogService audit;
    private final McpInvocationRepository invocations;
    private final OperatingSystemCapabilityDetector capabilityDetector;
    private final ObjectMapper objectMapper;

    public McpResourceApplicationService(
            ApprovalService approvals,
            ExecutionCoordinator executions,
            AuditLogService audit,
            McpInvocationRepository invocations,
            OperatingSystemCapabilityDetector capabilityDetector,
            ObjectMapper objectMapper
    ) {
        this.approvals = approvals;
        this.executions = executions;
        this.audit = audit;
        this.invocations = invocations;
        this.capabilityDetector = capabilityDetector;
        this.objectMapper = objectMapper;
    }

    public List<McpResourceDescriptor> list(McpIdentity identity, String sessionId) {
        requireResourceAccess(identity);
        Map<String, McpResourceDescriptor> resources = new java.util.TreeMap<>();
        if (identity.actor().hasPermission(Permission.READ_OS_CONTEXT)) {
            put(resources, descriptor(CAPABILITIES_URI, "os-capabilities", "OS capabilities",
                    "Detected bounded operating-system command capabilities"));
        }
        if (identity.actor().hasPermission(Permission.VIEW_APPROVAL)) {
        approvals.listApprovals(0, 20).forEach(approval -> put(resources,
                    descriptor("safeops://approvals/" + approval.approvalId(), "approval-" + approval.approvalId(),
                "Approval status", "Approval status without raw arguments")));
        }
        if (identity.actor().hasPermission(Permission.VIEW_AUDIT)) {
        audit.listTraces(0, 20).forEach(trace -> put(resources,
                    descriptor("safeops://audits/" + trace.getTraceId(), "audit-" + trace.getTraceId(),
                            "Audit trace", "Signed audit event envelope without private reasoning")));
        }
        invocations.list(20).forEach(invocation -> {
            if (identity.actor().hasPermission(Permission.READ_OS_CONTEXT)) {
                put(resources, descriptor("safeops://contexts/" + invocation.traceId() + "/evidence",
                        "evidence-" + invocation.traceId(), "Collection evidence",
                        "Bounded structured evidence for an MCP invocation"));
            }
            if (identity.actor().hasPermission(Permission.VIEW_EXECUTION_OUTPUT)
                    && !invocation.executionId().isBlank()) {
                String base = "safeops://executions/" + invocation.executionId();
                put(resources, descriptor(base, "execution-" + invocation.executionId(),
                    "Execution status", "Persistent execution status"));
                put(resources, descriptor(base + "/result", "execution-result-" + invocation.executionId(),
                        "Execution result", "Bounded verified result metadata without stdout or stderr"));
            }
        });
        return List.copyOf(resources.values());
    }

    public McpResourceDocument read(McpIdentity identity, String sessionId, String uri) {
        requireResourceAccess(identity);
        if (uri == null || uri.length() > 512) {
            throw unavailable();
        }
        Map<String, Object> body;
        if (CAPABILITIES_URI.equals(uri)) {
            requirePermission(identity, Permission.READ_OS_CONTEXT);
            body = capabilities();
        } else if (APPROVAL_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.VIEW_APPROVAL);
            body = approval(identity, capture(APPROVAL_URI, uri));
        } else if (EXECUTION_RESULT_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.VIEW_EXECUTION_OUTPUT);
            body = executionResult(identity, capture(EXECUTION_RESULT_URI, uri));
        } else if (EXECUTION_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.VIEW_EXECUTION_OUTPUT);
            body = execution(identity, capture(EXECUTION_URI, uri));
        } else if (AUDIT_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.VIEW_AUDIT);
            body = trace(identity, capture(AUDIT_URI, uri));
        } else if (TRACE_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.VIEW_AUDIT);
            body = trace(identity, capture(TRACE_URI, uri));
        } else if (EVIDENCE_URI.matcher(uri).matches()) {
            requirePermission(identity, Permission.READ_OS_CONTEXT);
            body = evidence(identity, capture(EVIDENCE_URI, uri));
        } else {
            throw unavailable();
        }
        auditResourceRead(identity, uri);
        return new McpResourceDocument(uri, json(body));
    }

    private Map<String, Object> capabilities() {
        OperatingSystemCapabilities value = capabilityDetector.capabilities();
        List<Map<String, Object>> commands = value.commands().values().stream()
                .sorted(Comparator.comparing(CommandCapability::name))
                .map(command -> Map.<String, Object>of(
                        "name", command.name(), "available", command.available(), "version", command.version()))
                .toList();
        return Map.of(
                "schemaVersion", "1.0", "osFamily", value.osFamily(), "distribution", value.distribution(),
                "osVersion", value.version(), "systemd", value.systemd(), "procFilesystem", value.procFilesystem(),
                "privileged", value.privileged(), "hostId", value.hostId(),
                "detectedAt", value.detectedAt().toString(), "commands", commands);
    }

    private Map<String, Object> approval(McpIdentity identity, String approvalId) {
        ApprovalRecord value = approvals.findApproval(approvalId).orElseThrow(this::unavailable);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", "1.0");
        result.put("approvalId", value.approvalId());
        result.put("traceId", value.traceId());
        result.put("toolName", value.toolName());
        result.put("riskLevel", value.riskLevel().name());
        result.put("actionHash", value.actionHash());
        result.put("status", value.status().name());
        result.put("createdAt", value.createdAt().toString());
        result.put("expiresAt", value.expiresAt().toString());
        result.put("decidedAt", value.decidedAt() == null ? "" : value.decidedAt().toString());
        return result;
    }

    private Map<String, Object> execution(McpIdentity identity, String executionId) {
        ExecutionRecord value = executions.find(executionId).orElseThrow(this::unavailable);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", "1.0");
        result.put("executionId", value.executionId());
        result.put("approvalId", value.approvalId());
        result.put("traceId", value.traceId());
        result.put("toolName", value.toolName());
        result.put("status", value.status().name());
        result.put("executionSuccess", value.executionSuccess());
        result.put("verified", value.verified());
        result.put("failureCode", value.failureCode());
        result.put("verificationReason", value.verificationReason());
        result.put("createdAt", value.createdAt().toString());
        result.put("updatedAt", value.updatedAt().toString());
        return result;
    }

    private Map<String, Object> executionResult(McpIdentity identity, String executionId) {
        Map<String, Object> result = new LinkedHashMap<>(execution(identity, executionId));
        result.put("resourceKind", "execution-result");
        result.put("outputIncluded", false);
        return result;
    }

    private Map<String, Object> trace(McpIdentity identity, String traceId) {
        AuditTrace value = audit.findTrace(traceId).orElseThrow(this::unavailable);
        List<Map<String, Object>> events = value.getEvents().stream().map(event -> Map.<String, Object>of(
                "sequence", event.sequence(), "eventType", event.eventType().name(),
                "eventTime", event.eventTime().toString(), "success", event.success(),
                "keyId", event.keyId(), "previousHash", event.previousHash(), "eventHash", event.eventHash()))
                .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", "1.0");
        result.put("traceId", value.getTraceId());
        result.put("status", value.getStatus());
        result.put("startedAt", value.getStartedAt().toString());
        result.put("endedAt", value.getEndedAt() == null ? "" : value.getEndedAt().toString());
        result.put("events", events);
        return result;
    }

    private Map<String, Object> evidence(McpIdentity identity, String traceId) {
        McpInvocation value = invocations.findByTrace(traceId).orElseThrow(this::unavailable);
        return Map.of("schemaVersion", "1.0", "traceId", value.traceId(), "toolName", value.toolName(),
                "toolVersion", value.toolVersion(), "status", value.status().name(), "result", value.result());
    }

    private void auditResourceRead(McpIdentity identity, String uri) {
        AuditTrace trace = audit.startTrace("MCP resources/read");
        audit.append(trace.getTraceId(), AuditEvent.success(trace.getTraceId(), AuditEventType.MCP_RESOURCE_READ,
                Map.of("actorId", identity.actor().actorId(), "requestId", identity.requestId(), "uri", uri)));
        audit.finish(trace.getTraceId(), "SUCCESS", "MCP resource read completed");
    }

    private void requireResourceAccess(McpIdentity identity) {
        if (identity == null || !identity.hasScope(RESOURCES_READ_SCOPE)
                || !identity.actor().hasPermission(Permission.READ_MCP_RESOURCES)) {
            throw new McpAccessDeniedException("MCP resource is unavailable");
        }
    }

    private void requirePermission(McpIdentity identity, Permission permission) {
        if (!identity.actor().hasPermission(permission)) {
            throw unavailable();
        }
    }

    private String capture(Pattern pattern, String uri) {
        Matcher matcher = pattern.matcher(uri);
        if (!matcher.matches()) {
            throw unavailable();
        }
        return matcher.group(1);
    }

    private McpAccessDeniedException unavailable() {
        return new McpAccessDeniedException("MCP resource is unavailable");
    }

    private String json(Map<String, Object> value) {
        try {
            String result = objectMapper.writeValueAsString(value);
            if (result.length() > 262_144) {
                throw new IllegalStateException("MCP resource exceeds the response limit");
            }
            return result;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("MCP resource serialization failed", exception);
        }
    }

    private McpResourceDescriptor descriptor(String uri, String name, String title, String description) {
        return new McpResourceDescriptor(uri, name, title, description);
    }

    private void put(Map<String, McpResourceDescriptor> resources, McpResourceDescriptor descriptor) {
        resources.putIfAbsent(descriptor.uri(), descriptor);
    }
}

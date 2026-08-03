package com.cup.opsagent.mcp;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.approval.ApprovalStatus;
import com.cup.opsagent.approval.ExecutionLease;
import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditTrace;
import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.Permission;
import com.cup.opsagent.execution.ExecutionCoordinator;
import com.cup.opsagent.execution.ExecutionOutcome;
import com.cup.opsagent.safety.PolicyDecision;
import com.cup.opsagent.safety.PolicyDecisionType;
import com.cup.opsagent.safety.SafetyEvaluation;
import com.cup.opsagent.safety.SafetyOrchestrator;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolRegistry;
import com.cup.opsagent.verifier.VerificationContext;
import com.cup.opsagent.verifier.VerificationOrchestrator;
import com.cup.opsagent.verifier.VerificationResult;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Profile({"mcp-http", "mcp-stdio"})
public class McpToolApplicationService {

    public static final String TOOLS_READ_SCOPE = "safeops.tools.read";
    public static final String TOOLS_CALL_SCOPE = "safeops.tools.call";

    private final ToolRegistry toolRegistry;
    private final SafetyOrchestrator safety;
    private final ApprovalService approvalService;
    private final ExecutionCoordinator executionCoordinator;
    private final VerificationOrchestrator verification;
    private final AuditLogService audit;
    private final McpInvocationRepository invocations;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Object[] approvalStripes = new Object[256];

    @Autowired
    public McpToolApplicationService(
            ToolRegistry toolRegistry,
            SafetyOrchestrator safety,
            ApprovalService approvalService,
            ExecutionCoordinator executionCoordinator,
            VerificationOrchestrator verification,
            AuditLogService audit,
            McpInvocationRepository invocations,
            org.springframework.transaction.PlatformTransactionManager transactionManager
    ) {
        this(toolRegistry, safety, approvalService, executionCoordinator, verification, audit, invocations,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    McpToolApplicationService(
            ToolRegistry toolRegistry,
            SafetyOrchestrator safety,
            ApprovalService approvalService,
            ExecutionCoordinator executionCoordinator,
            VerificationOrchestrator verification,
            AuditLogService audit,
            McpInvocationRepository invocations,
            TransactionTemplate transactions,
            Clock clock
    ) {
        this.toolRegistry = toolRegistry;
        this.safety = safety;
        this.approvalService = approvalService;
        this.executionCoordinator = executionCoordinator;
        this.verification = verification;
        this.audit = audit;
        this.invocations = invocations;
        this.transactions = transactions;
        this.clock = clock;
        java.util.Arrays.setAll(approvalStripes, ignored -> new Object());
    }

    public List<ToolDefinition> listTools(McpIdentity identity, String sessionId) {
        requireScope(identity, TOOLS_READ_SCOPE);
        String sessionRef = sha256(sessionId);
        List<ToolDefinition> visible = toolRegistry.listMcpExposedDefinitions().stream()
                .filter(definition -> allowed(identity.actor(), definition))
                .sorted(Comparator.comparing(ToolDefinition::name).thenComparing(ToolDefinition::version))
                .toList();
        AuditTrace trace = audit.startTrace("MCP tools/list");
        audit.append(trace.getTraceId(), AuditEvent.success(trace.getTraceId(), AuditEventType.MCP_TOOL_LISTED,
                Map.of("actorId", identity.actor().actorId(), "sessionRef", sessionRef,
                        "toolCount", visible.size(), "requestId", identity.requestId())));
        audit.finish(trace.getTraceId(), "SUCCESS", "MCP tool discovery completed");
        return visible;
    }

    ToolDefinition visibleDefinition(McpIdentity identity, String toolName) {
        return toolRegistry.findDefinition(toolName)
                .filter(ToolDefinition::mcpExposed)
                .filter(candidate -> allowed(identity.actor(), candidate))
                .orElseThrow(() -> new McpAccessDeniedException("MCP tool call is unavailable"));
    }

    public McpToolCallOutcome call(
            McpIdentity identity,
            String sessionId,
            String toolName,
            Map<String, Object> arguments
    ) {
        return call(identity, sessionId, toolName, arguments, "");
    }

    public McpToolCallOutcome call(
            McpIdentity identity,
            String sessionId,
            String toolName,
            Map<String, Object> arguments,
            String clientIdempotencyKey
    ) {
        requireScope(identity, TOOLS_CALL_SCOPE);
        if (!identity.actor().hasPermission(Permission.CALL_MCP_TOOLS)) {
            throw new McpAccessDeniedException("MCP tool call is unavailable");
        }
        ToolDefinition definition = visibleDefinition(identity, toolName);
        Map<String, Object> safeArguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        String sessionRef = sha256(sessionId);
        AuditTrace trace = audit.startTrace("MCP tools/call " + definition.name());
        String traceId = trace.getTraceId();
        audit.append(traceId, AuditEvent.success(traceId, AuditEventType.MCP_TOOL_CALL_RECEIVED, Map.of(
                "requestId", identity.requestId(), "actorId", identity.actor().actorId(),
                "sessionRef", sessionRef, "toolName", definition.name(), "toolVersion", definition.version())));
        audit.append(traceId, AuditEvent.success(traceId, AuditEventType.REQUEST_RECEIVED, Map.of(
                "requestId", identity.requestId(), "actorId", identity.actor().actorId(),
                "toolName", definition.name(), "source", "mcp")));

        ToolCall toolCall = new ToolCall(
                definition.name(), safeArguments, traceId, "mcp-call",
                identity.actor().actorId(), "", "", definition.version(), "", null, "");
        SafetyEvaluation evaluation = safety.checkDetailed(definition.name(), toolCall);
        appendSafetyAudit(traceId, definition, evaluation);
        PolicyDecision decision = evaluation.policyDecision();
        if (decision.type() == PolicyDecisionType.BLOCK) {
            audit.append(traceId, AuditEvent.failure(traceId, AuditEventType.REQUEST_REJECTED,
                    Map.of("toolName", definition.name(), "matchedRuleIds", matchedRules(evaluation)),
                    "MCP request rejected by deterministic safety controls"));
            audit.append(traceId, AuditEvent.failure(traceId, AuditEventType.MCP_TOOL_CALL_REJECTED,
                    Map.of("toolName", definition.name(), "matchedRuleIds", matchedRules(evaluation)), "MCP tool call rejected"));
            audit.finish(traceId, "DENIED", "MCP tool call denied");
            return new McpToolCallOutcome("DENIED", traceId, "", "", "", null, "",
                    Map.of("effectiveRisk", decision.riskLevel().name(), "matchedRuleIds", matchedRules(evaluation)));
        }
        audit.append(traceId, AuditEvent.success(traceId, AuditEventType.REQUEST_VALIDATED,
                Map.of("toolName", definition.name(), "effectiveRisk", decision.riskLevel().name())));

        String actionHash = ActionHasher.hash(definition.name(), safeArguments, definition.riskLevel());
        String idempotencyKey = invocationKey(identity, sessionRef, definition, actionHash, clientIdempotencyKey);
        McpInvocation candidate = new McpInvocation(
                idempotencyKey, sessionRef, identity.actor().actorId(),
                definition.name(), definition.version(), safeArguments, traceId, "", "",
                McpInvocationStatus.RECEIVED, Map.of(), clock.instant(), clock.instant());

        if (decision.type() == PolicyDecisionType.WAITING_APPROVAL) {
            McpInvocation invocation;
            synchronized (approvalStripes[(idempotencyKey.hashCode() & Integer.MAX_VALUE) % approvalStripes.length]) {
                invocation = transactions.execute(
                        status -> createApprovalInvocation(candidate, identity, definition, decision));
            }
            if (invocation == null) {
                throw new IllegalStateException("MCP approval transaction returned no result");
            }
            finishReplayTraceIfNeeded(traceId, invocation);
            return resumeApprovalInvocation(identity, definition, invocation, actionHash);
        }

        McpInvocationRepository.CreateResult created = invocations.createOrGet(candidate);
        if (!created.created()) {
            assertSameInvocation(candidate, created.invocation());
            finishReplayTraceIfNeeded(traceId, created.invocation());
            return outcomeFromExisting(created.invocation(), actionHash);
        }
        if (!definition.readOnly()) {
            invocations.finish(idempotencyKey, McpInvocationStatus.FAILED,
                    Map.of("failureCode", "APPROVAL_PATH_REQUIRED"), clock.instant());
            audit.finish(traceId, "FAILED", "MCP state-changing call did not enter the approval path");
            throw new IllegalStateException("state-changing MCP tools require the approval execution path");
        }
        OpsTool tool = toolRegistry.findTool(definition.name()).orElseThrow();
        ToolExecutionResult execution;
        VerificationResult verified;
        try {
            audit.append(traceId, AuditEvent.success(traceId, AuditEventType.CONTEXT_COLLECTION_PLANNED,
                    Map.of("toolName", definition.name(), "toolVersion", definition.version())));
            audit.append(traceId, AuditEvent.success(traceId, AuditEventType.CONTEXT_COLLECTION_STARTED,
                    Map.of("toolName", definition.name())));
            audit.append(traceId, AuditEvent.success(traceId, AuditEventType.CONTEXT_TOOL_CALLED,
                    Map.of("toolName", definition.name(), "toolVersion", definition.version())));
            execution = tool.execute(toolCall);
            verified = verification.verify(new VerificationContext(
                    "MCP bounded context collection", traceId, toolCall, definition, execution));
        } catch (RuntimeException exception) {
            Map<String, Object> failure = Map.of("success", false, "verified", false,
                    "failureCode", "MCP_APPLICATION_EXECUTION_FAILED");
            invocations.finish(idempotencyKey, McpInvocationStatus.FAILED,
                    failure, clock.instant());
            audit.append(traceId, AuditEvent.failure(traceId, AuditEventType.CONTEXT_TOOL_FAILED,
                    Map.of("toolName", definition.name()), "MCP context collection failed"));
            audit.append(traceId, AuditEvent.failure(traceId, AuditEventType.CONTEXT_COLLECTION_COMPLETED,
                    Map.of("toolName", definition.name(), "success", false), "MCP context collection failed"));
            audit.finish(traceId, "FAILED", "MCP context collection failed");
            return new McpToolCallOutcome("FAILED", traceId, "", "", actionHash, null,
                    "safeops://contexts/" + traceId + "/evidence", failure);
        }
        Map<String, Object> result = new LinkedHashMap<>(execution.structuredOutput());
        result.put("success", execution.success());
        result.put("verified", verified.verified());
        result.put("failureCode", execution.failureCode() == null ? "" : execution.failureCode().name());
        result.put("verificationReason", verified.reason());
        result.put("evidenceHash", execution.evidenceHash());
        invocations.finish(idempotencyKey,
                execution.success() && verified.verified() ? McpInvocationStatus.COMPLETED : McpInvocationStatus.FAILED,
                result, clock.instant());
        audit.append(traceId, AuditEvent.success(traceId,
                execution.success() ? AuditEventType.CONTEXT_TOOL_SUCCEEDED : AuditEventType.CONTEXT_TOOL_FAILED,
                Map.of("toolName", definition.name(), "success", execution.success(),
                        "verified", verified.verified(), "evidenceHash", execution.evidenceHash())));
        audit.append(traceId, AuditEvent.success(traceId, AuditEventType.CONTEXT_COLLECTION_COMPLETED,
                Map.of("toolName", definition.name(), "success", execution.success(),
                        "verified", verified.verified(), "evidenceHash", execution.evidenceHash())));
        audit.finish(traceId, execution.success() && verified.verified() ? "SUCCESS" : "FAILED",
                "MCP context collection completed");
        return new McpToolCallOutcome(
                execution.success() && verified.verified() ? "COMPLETED" : "FAILED",
                traceId, "", "", actionHash, null,
                "safeops://contexts/" + traceId + "/evidence", result);
    }

    private McpInvocation createApprovalInvocation(
            McpInvocation candidate,
            McpIdentity identity,
            ToolDefinition definition,
            PolicyDecision decision
    ) {
        McpInvocationRepository.CreateResult created = invocations.createOrGet(candidate);
        if (!created.created()) {
            assertSameInvocation(candidate, created.invocation());
            return created.invocation();
        }
        ApprovalRecord approval = approvalService.requestApproval(
                candidate.traceId(), "mcp-call", identity.actor().actorId(),
                definition.name(), candidate.arguments(), decision.riskLevel(), decision.reason());
        McpInvocation invocation = invocations.setApproval(
                candidate.idempotencyKey(), approval.approvalId(), clock.instant());
        audit.append(candidate.traceId(), AuditEvent.success(candidate.traceId(), AuditEventType.MCP_TOOL_CALL_APPROVAL_REQUIRED,
                Map.of("approvalId", approval.approvalId(), "actionHash", approval.actionHash(),
                        "expiresAt", approval.expiresAt().toString(), "toolName", definition.name())));
        audit.append(candidate.traceId(), AuditEvent.success(candidate.traceId(), AuditEventType.APPROVAL_REQUESTED,
                Map.of("approvalId", approval.approvalId(), "actionHash", approval.actionHash(),
                        "expiresAt", approval.expiresAt().toString(), "toolName", definition.name(),
                        "requesterId", identity.actor().actorId())));
        audit.finish(candidate.traceId(), "APPROVAL_REQUIRED", "MCP tool call requires human approval");
        return invocation;
    }

    private McpToolCallOutcome resumeApprovalInvocation(
            McpIdentity identity,
            ToolDefinition definition,
            McpInvocation invocation,
            String actionHash
    ) {
        if (invocation.status() == McpInvocationStatus.QUEUED || !invocation.executionId().isBlank()) {
            return outcomeFromExisting(invocation, actionHash);
        }
        ApprovalRecord approval = approvalService.findApproval(invocation.approvalId())
                .orElseThrow(() -> new McpAccessDeniedException("MCP invocation state is unavailable"));
        if (approval.status() == ApprovalStatus.PENDING && clock.instant().isBefore(approval.expiresAt())) {
            return new McpToolCallOutcome("APPROVAL_REQUIRED", invocation.traceId(), approval.approvalId(), "",
                    approval.actionHash(), approval.expiresAt(), "safeops://approvals/" + approval.approvalId(), Map.of());
        }
        if (approval.status() == ApprovalStatus.REJECTED || approval.status() == ApprovalStatus.EXPIRED
                || (approval.status() == ApprovalStatus.PENDING && !clock.instant().isBefore(approval.expiresAt()))) {
            invocations.finish(invocation.idempotencyKey(), McpInvocationStatus.REJECTED,
                    Map.of("status", "REJECTED"), clock.instant());
            return new McpToolCallOutcome("REJECTED", invocation.traceId(), approval.approvalId(), "",
                    approval.actionHash(), approval.expiresAt(), "safeops://approvals/" + approval.approvalId(), Map.of());
        }
        ExecutionLease lease = approvalService.findLeaseByApproval(approval.approvalId())
                .orElseThrow(() -> new IllegalStateException("approved MCP invocation lease is unavailable"));
        audit.append(invocation.traceId(), AuditEvent.success(invocation.traceId(), AuditEventType.LEASE_ISSUED,
                Map.of("approvalId", approval.approvalId(), "leaseId", lease.leaseId(),
                        "actionHash", lease.actionHash(), "expiresAt", lease.expiresAt().toString())));
        McpInvocation queued = transactions.execute(status -> {
            ExecutionOutcome outcome = executionCoordinator.submit(
                    invocation.idempotencyKey(), lease, approval, definition.name(), invocation.arguments());
            return invocations.setExecution(invocation.idempotencyKey(),
                    outcome.execution().executionId(), clock.instant());
        });
        if (queued == null) {
            throw new IllegalStateException("MCP execution submission returned no result");
        }
        return new McpToolCallOutcome("QUEUED", queued.traceId(), queued.approvalId(), queued.executionId(),
                actionHash, null, "safeops://executions/" + queued.executionId(), Map.of());
    }

    private McpToolCallOutcome outcomeFromExisting(McpInvocation invocation, String actionHash) {
        return switch (invocation.status()) {
            case APPROVAL_REQUIRED -> new McpToolCallOutcome("APPROVAL_REQUIRED", invocation.traceId(),
                    invocation.approvalId(), "", actionHash, null,
                    "safeops://approvals/" + invocation.approvalId(), invocation.result());
            case QUEUED -> new McpToolCallOutcome("QUEUED", invocation.traceId(), invocation.approvalId(),
                    invocation.executionId(), actionHash, null,
                    "safeops://executions/" + invocation.executionId(), invocation.result());
            case COMPLETED -> new McpToolCallOutcome("COMPLETED", invocation.traceId(), "", "", actionHash,
                    null, "safeops://contexts/" + invocation.traceId() + "/evidence", invocation.result());
            case FAILED, REJECTED -> new McpToolCallOutcome(invocation.status().name(), invocation.traceId(),
                    invocation.approvalId(), invocation.executionId(), actionHash, null,
                    invocation.executionId().isBlank() ? "" : "safeops://executions/" + invocation.executionId(),
                    invocation.result());
            case RECEIVED -> new McpToolCallOutcome("IN_PROGRESS", invocation.traceId(), "", "", actionHash,
                    null, "safeops://contexts/" + invocation.traceId() + "/evidence", Map.of());
        };
    }

    private void finishReplayTraceIfNeeded(String requestTraceId, McpInvocation invocation) {
        if (requestTraceId.equals(invocation.traceId())) {
            return;
        }
        audit.append(requestTraceId, AuditEvent.success(requestTraceId, AuditEventType.MCP_IDEMPOTENCY_REPLAY,
                Map.of("originalTraceId", invocation.traceId(), "status", invocation.status().name())));
        audit.finish(requestTraceId, "DUPLICATE", "MCP idempotent replay returned the original invocation");
    }

    private void assertSameInvocation(McpInvocation requested, McpInvocation existing) {
        if (!requested.actorId().equals(existing.actorId())
                || !requested.toolName().equals(existing.toolName())
                || !requested.toolVersion().equals(existing.toolVersion())
                || !requested.arguments().equals(existing.arguments())) {
            throw new McpAccessDeniedException("MCP idempotency key is already bound to another request");
        }
    }

    private void appendSafetyAudit(String traceId, ToolDefinition definition, SafetyEvaluation evaluation) {
        audit.append(traceId, AuditEvent.success(traceId, AuditEventType.INTENT_VALIDATION_STARTED,
                Map.of("toolName", definition.name())));
        if (evaluation.intentDecision() != null) {
            evaluation.intentDecision().matchedRuleIds().forEach(ruleId -> audit.append(traceId,
                    AuditEvent.success(traceId, AuditEventType.INTENT_RULE_MATCHED,
                            Map.of("toolName", definition.name(), "ruleId", ruleId,
                                    "policyVersion", evaluation.intentDecision().policyVersion()))));
            AuditEventType event = switch (evaluation.intentDecision().decision()) {
                case ALLOW -> AuditEventType.INTENT_ALLOWED;
                case REQUIRE_APPROVAL -> AuditEventType.INTENT_APPROVAL_REQUIRED;
                case DENY -> AuditEventType.INTENT_DENIED;
            };
            audit.append(traceId, AuditEvent.success(traceId, event,
                    Map.of("toolName", definition.name(),
                            "effectiveRisk", evaluation.intentDecision().effectiveRisk().name(),
                            "matchedRuleIds", evaluation.intentDecision().matchedRuleIds(),
                            "policyVersion", evaluation.intentDecision().policyVersion())));
        }
        if (evaluation.argumentValidation() != null) {
            audit.append(traceId, AuditEvent.success(traceId, AuditEventType.TOOL_ARGUMENT_VALIDATION_STARTED,
                    Map.of("toolName", definition.name())));
            AuditEventType argumentEvent = evaluation.argumentValidation().valid()
                    ? AuditEventType.TOOL_ARGUMENT_VALIDATION_PASSED
                    : AuditEventType.TOOL_ARGUMENT_VALIDATION_DENIED;
            audit.append(traceId, AuditEvent.success(traceId, argumentEvent,
                    Map.of("toolName", definition.name(),
                            "matchedRuleIds", evaluation.argumentValidation().ruleIds())));
        }
        if (evaluation.argumentValidation() != null && evaluation.argumentValidation().valid()) {
            audit.append(traceId, AuditEvent.success(traceId, AuditEventType.POLICY_EVALUATED,
                    Map.of("toolName", definition.name(), "decision", evaluation.policyDecision().type().name(),
                            "effectiveRisk", evaluation.policyDecision().riskLevel().name())));
        }
    }

    private List<String> matchedRules(SafetyEvaluation evaluation) {
        if (evaluation.argumentValidation() != null && !evaluation.argumentValidation().valid()) {
            return evaluation.argumentValidation().ruleIds();
        }
        if (evaluation.intentDecision() != null) {
            return evaluation.intentDecision().matchedRuleIds();
        }
        return evaluation.schemaValidation().ruleIds();
    }

    private boolean allowed(Actor actor, ToolDefinition definition) {
        if (!actor.hasPermission(Permission.CALL_MCP_TOOLS)) {
            return false;
        }
        return definition.requiredPermissions().stream().allMatch(requirement -> switch (requirement) {
            case READ_ONLY_OS, SERVICE_READ -> actor.hasPermission(Permission.READ_OS_CONTEXT);
            case SERVICE_CONTROL -> actor.hasPermission(Permission.EXECUTE_APPROVED_ACTION);
            case ADMIN_ONLY -> actor.roles().contains(com.cup.opsagent.auth.Role.ADMIN);
            case NONE -> false;
        });
    }

    private void requireScope(McpIdentity identity, String scope) {
        if (identity == null || !identity.hasScope(scope)) {
            throw new McpAccessDeniedException("MCP capability is unavailable");
        }
    }

    private String invocationKey(
            McpIdentity identity,
            String sessionRef,
            ToolDefinition definition,
            String actionHash,
            String clientKey
    ) {
        String normalizedClientKey = clientKey == null ? "" : clientKey.trim();
        if (!normalizedClientKey.isEmpty()
                && !normalizedClientKey.matches("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")) {
            throw new IllegalArgumentException("MCP idempotency key must be 1-128 safe ASCII characters");
        }
        Actor actor = identity.actor();
        String requestIdentity = normalizedClientKey.isEmpty()
                ? "request|" + sessionRef + "|" + identity.requestId()
                : "client|" + normalizedClientKey;
        return sha256(actor.actorId() + "|" + requestIdentity + "|"
                + definition.name() + "|" + definition.version() + "|" + actionHash);
    }

    private String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}

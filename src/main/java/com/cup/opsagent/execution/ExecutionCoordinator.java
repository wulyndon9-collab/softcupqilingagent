package com.cup.opsagent.execution;

import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.approval.ApprovedActionExecutor;
import com.cup.opsagent.approval.ApprovedActionResult;
import com.cup.opsagent.approval.ExecutionLease;
import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.cup.opsagent.tool.core.ToolRegistry;
import com.cup.opsagent.planner.llm.provider.LlmSafeLogSanitizer;
import com.cup.opsagent.observability.OpsMetrics;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class ExecutionCoordinator {

    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final ScheduledExecutorService HEARTBEAT_EXECUTOR = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "safeops-execution-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    private final ExecutionRepository executionRepository;
    private final ApprovedActionExecutor actionExecutor;
    private final ApprovalService approvalService;
    private final ToolRegistry toolRegistry;
    private final AuditLogService auditLogService;
    private final Clock clock;
    private final String workerId;
    private final OpsMetrics metrics;

    @Autowired
    public ExecutionCoordinator(
            ExecutionRepository executionRepository,
            ApprovedActionExecutor actionExecutor,
            ApprovalService approvalService,
            ToolRegistry toolRegistry,
            AuditLogService auditLogService,
            OpsMetrics metrics
    ) {
        this(executionRepository, actionExecutor, approvalService, toolRegistry, auditLogService, Clock.systemUTC(),
                ManagementFactory.getRuntimeMXBean().getName() + "-" + UUID.randomUUID(), metrics);
    }

    ExecutionCoordinator(
            ExecutionRepository executionRepository,
            ApprovedActionExecutor actionExecutor,
            ApprovalService approvalService,
            ToolRegistry toolRegistry,
            AuditLogService auditLogService,
            Clock clock,
            String workerId
    ) {
        this(executionRepository, actionExecutor, approvalService, toolRegistry, auditLogService, clock, workerId,
                OpsMetrics.NOOP);
    }

    ExecutionCoordinator(
            ExecutionRepository executionRepository,
            ApprovedActionExecutor actionExecutor,
            ApprovalService approvalService,
            ToolRegistry toolRegistry,
            AuditLogService auditLogService,
            Clock clock,
            String workerId,
            OpsMetrics metrics
    ) {
        this.executionRepository = executionRepository;
        this.actionExecutor = actionExecutor;
        this.approvalService = approvalService;
        this.toolRegistry = toolRegistry;
        this.auditLogService = auditLogService;
        this.clock = clock;
        this.workerId = workerId;
        this.metrics = metrics == null ? OpsMetrics.NOOP : metrics;
    }

    public ExecutionOutcome execute(
            String requestedIdempotencyKey,
            ExecutionLease lease,
            ApprovalRecord approval,
            String toolName,
            Map<String, Object> arguments
    ) {
        ExecutionOutcome submitted = submit(requestedIdempotencyKey, lease, approval, toolName, arguments);
        ExecutionRecord current = submitted.execution();
        if (current.status().terminal()) {
            return submitted;
        }
        Instant now = clock.instant();
        ExecutionRecord claimed = executionRepository.claim(
                current.executionId(), workerId, now, now.plus(LOCK_TTL)).orElse(null);
        if (claimed == null) {
            return new ExecutionOutcome(executionRepository.findById(current.executionId()).orElseThrow(), true);
        }
        return runClaimed(claimed, submitted.duplicate());
    }

    public ExecutionOutcome submit(
            String requestedIdempotencyKey,
            ExecutionLease lease,
            ApprovalRecord approval,
            String toolName,
            Map<String, Object> arguments
    ) {
        String idempotencyKey = normalizeKey(requestedIdempotencyKey, lease.leaseId());
        OpsTool tool = toolRegistry.findTool(toolName)
                .orElseThrow(() -> new IllegalArgumentException("tool not found: " + toolName));
        ToolDefinition definition = tool.definition();
        String requestedActionHash = ActionHasher.hash(toolName, arguments, definition.riskLevel());
        if (!lease.actionHash().equals(requestedActionHash)) {
            throw new IllegalStateException("execution request does not match the approved action hash");
        }
        Instant now = clock.instant();
        ExecutionRecord requested = new ExecutionRecord(
                UUID.randomUUID().toString(), idempotencyKey, lease.leaseId(), approval.approvalId(), approval.traceId(),
                lease.actionHash(), toolName, arguments, definition.idempotency(), ExecutionStatus.PENDING,
                "", null, null, now, now, null, null, null, null, "", "", ""
        );
        ExecutionRecord current = executionRepository.createOrGet(requested);
        boolean duplicate = !current.executionId().equals(requested.executionId());
        assertSameRequest(current, lease, toolName, arguments);
        metrics.executionRequested(duplicate);
        if (!duplicate) {
            auditLogService.append(approval.traceId(), AuditEvent.success(approval.traceId(), AuditEventType.EXECUTION_REQUESTED,
                    Map.of("executionId", current.executionId(), "approvalId", approval.approvalId(),
                            "leaseId", lease.leaseId(), "toolName", toolName, "idempotency", definition.idempotency().name())));
        }
        return new ExecutionOutcome(current, duplicate);
    }

    public Optional<ExecutionOutcome> runNextPending() {
        Instant now = clock.instant();
        return executionRepository.claimNext(workerId, now, now.plus(LOCK_TTL))
                .map(claimed -> runClaimed(claimed, false));
    }

    public Optional<ExecutionRecord> find(String executionId) {
        return executionRepository.findById(executionId);
    }

    public ExecutionRecord cancel(String executionId, String requestedBy, String reason) {
        String safeReason = requireReason(reason);
        ExecutionRecord current = executionRepository.findById(executionId)
                .orElseThrow(() -> new java.util.NoSuchElementException("execution not found"));
        auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(),
                AuditEventType.EXECUTION_CANCEL_REQUESTED,
                Map.of("executionId", executionId, "requestedBy", requestedBy, "reason", safeReason)));
        ExecutionRecord cancelled = executionRepository.requestCancellation(
                executionId, "cancellation requested: " + safeReason, clock.instant());
        AuditEventType eventType = cancelled.status() == ExecutionStatus.CANCELLED
                ? AuditEventType.EXECUTION_CANCELLED
                : cancelled.status() == ExecutionStatus.RECOVERY_REQUIRED
                ? AuditEventType.EXECUTION_UNCERTAIN
                : AuditEventType.EXECUTION_CANCEL_IGNORED;
        auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(), eventType,
                Map.of("executionId", executionId, "status", cancelled.status().name(), "requestedBy", requestedBy)));
        if (cancelled.status() == ExecutionStatus.RECOVERY_REQUIRED) {
            metrics.executionRecovery("failure");
        }
        return cancelled;
    }

    public ExecutionRecord resolveRecovery(
            String executionId,
            RecoveryResolution resolution,
            String resolvedBy,
            String reason
    ) {
        String safeReason = requireReason(reason);
        ExecutionRecord current = executionRepository.findById(executionId)
                .orElseThrow(() -> new java.util.NoSuchElementException("execution not found"));
        ExecutionRecord resolved = executionRepository.resolveRecovery(
                executionId, resolution, resolvedBy, safeReason, clock.instant());
        auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(),
                AuditEventType.EXECUTION_RECOVERY_RESOLVED,
                Map.of("executionId", executionId, "resolution", resolution.name(),
                        "resolvedBy", resolvedBy, "reason", safeReason, "status", resolved.status().name())));
        metrics.executionRecovery("success");
        return resolved;
    }

    private ExecutionOutcome runClaimed(ExecutionRecord current, boolean duplicate) {
        Instant metricsStartedAt = clock.instant();
        auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(), AuditEventType.EXECUTION_CLAIMED,
                Map.of("executionId", current.executionId(), "workerId", workerId)));
        metrics.executionClaimed();
        Instant startedAt = clock.instant();
        executionRepository.markRunning(current.executionId(), workerId, startedAt);
        ScheduledFuture<?> heartbeat = HEARTBEAT_EXECUTOR.scheduleAtFixedRate(
                () -> heartbeat(current), LOCK_TTL.toSeconds() / 3, LOCK_TTL.toSeconds() / 3, TimeUnit.SECONDS);
        try {
            toolRegistry.findTool(current.toolName())
                    .orElseThrow(() -> new IllegalStateException("registered execution tool is no longer available"));
            ApprovedActionResult result = actionExecutor.execute(
                    current.leaseId(), current.toolName(), current.arguments());
            boolean executed = result.executionResult().success();
            boolean verified = result.verificationResult().verified();
            ExecutionStatus status = executed
                    ? (verified ? ExecutionStatus.SUCCEEDED : ExecutionStatus.VERIFICATION_FAILED)
                    : ExecutionStatus.FAILED;
            Instant completedAt = clock.instant();
            ExecutionRecord completed = executionRepository.complete(
                    current.executionId(), workerId, status, executed, verified,
                    result.executionResult().failureCode() == null ? "" : result.executionResult().failureCode().name(),
                    result.verificationResult().reason(), completedAt);
            auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(), AuditEventType.EXECUTION_COMPLETED,
                    Map.of("executionId", completed.executionId(), "status", completed.status().name(),
                            "executionSuccess", executed, "verified", verified)));
            metrics.executionCompleted(completed.status(), Duration.between(metricsStartedAt, completedAt));
            return new ExecutionOutcome(completed, duplicate);
        } catch (RuntimeException exception) {
            Optional<ExecutionRecord> latest = executionRepository.findById(current.executionId());
            if (latest.filter(record -> record.status().terminal()).isPresent()) {
                ExecutionRecord terminal = latest.orElseThrow();
                metrics.executionCompleted(terminal.status(), Duration.between(metricsStartedAt, clock.instant()));
                return new ExecutionOutcome(latest.orElseThrow(), duplicate);
            }
            boolean leaseConsumed = approvalService.findLease(current.leaseId())
                    .map(ExecutionLease::consumed).orElse(false);
            Instant failedAt = clock.instant();
            if (leaseConsumed && current.idempotency() == ToolIdempotency.NON_IDEMPOTENT) {
                ExecutionRecord uncertain = executionRepository.markRecoveryRequired(
                        current.executionId(), workerId,
                        "execution failed after lease consumption; external side effect outcome is uncertain", failedAt);
                auditLogService.append(current.traceId(), AuditEvent.success(current.traceId(), AuditEventType.EXECUTION_UNCERTAIN,
                        Map.of("executionId", uncertain.executionId(), "status", uncertain.status().name())));
                metrics.executionRecovery("failure");
                metrics.executionCompleted(uncertain.status(), Duration.between(metricsStartedAt, failedAt));
                return new ExecutionOutcome(uncertain, duplicate);
            }
            ExecutionRecord failed = executionRepository.complete(
                    current.executionId(), workerId, ExecutionStatus.FAILED, false, false,
                    "EXECUTION_COORDINATION_FAILED", "execution failed before a confirmed result", failedAt);
            metrics.executionCompleted(failed.status(), Duration.between(metricsStartedAt, failedAt));
            return new ExecutionOutcome(failed, duplicate);
        } finally {
            heartbeat.cancel(false);
        }
    }

    public int recoverExpiredWorkerLocks() {
        int recovered = executionRepository.recoverExpired(clock.instant(), Duration.ofSeconds(5));
        if (recovered > 0) {
            metrics.executionRecovery("failure");
        }
        return recovered;
    }

    private void heartbeat(ExecutionRecord execution) {
        try {
            executionRepository.heartbeat(
                    execution.executionId(), workerId,
                    clock.instant(), clock.instant().plus(LOCK_TTL));
        } catch (RuntimeException ignored) {
            // A failed heartbeat is intentionally not retried here. The lock expiry scanner makes the outcome explicit.
        }
    }

    private String requireReason(String reason) {
        String sanitized = LlmSafeLogSanitizer.sanitizeForException(reason == null ? "" : reason).trim();
        if (sanitized.length() < 3 || sanitized.length() > 500) {
            throw new IllegalArgumentException("reason must contain 3-500 safe characters");
        }
        return sanitized;
    }

    private String normalizeKey(String requested, String leaseId) {
        String key = requested == null || requested.isBlank() ? "lease:" + leaseId : requested.trim();
        if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Idempotency-Key must be 1-128 safe ASCII characters");
        }
        return key;
    }

    private void assertSameRequest(
            ExecutionRecord existing,
            ExecutionLease lease,
            String toolName,
            Map<String, Object> arguments
    ) {
        if (!existing.leaseId().equals(lease.leaseId())
                || !existing.actionHash().equals(lease.actionHash())
                || !existing.toolName().equals(toolName)
                || !existing.arguments().equals(arguments == null ? Map.of() : Map.copyOf(arguments))) {
            throw new IllegalStateException("Idempotency-Key is already bound to a different execution request");
        }
    }
}

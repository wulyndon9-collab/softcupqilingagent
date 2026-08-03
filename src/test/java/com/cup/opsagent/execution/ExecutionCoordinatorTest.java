package com.cup.opsagent.execution;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.approval.ApprovalStatus;
import com.cup.opsagent.approval.ApprovedActionExecutor;
import com.cup.opsagent.approval.ApprovedActionResult;
import com.cup.opsagent.approval.ExecutionLease;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolRegistry;
import com.cup.opsagent.verifier.VerificationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-07-14T05:00:00Z");
    private static final String TOOL_NAME = "restart_service";
    private static final Map<String, Object> ARGUMENTS = Map.of("serviceName", "nginx");

    private final InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
    private final ApprovedActionExecutor actionExecutor = mock(ApprovedActionExecutor.class);
    private final ApprovalService approvalService = mock(ApprovalService.class);
    private final ToolRegistry toolRegistry = mock(ToolRegistry.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private ExecutionCoordinator coordinator;
    private ApprovalRecord approval;
    private ExecutionLease lease;

    @BeforeEach
    void setUp() {
        ToolDefinition definition = new ToolDefinition(
                TOOL_NAME, "restart", Map.of("serviceName", "string"), RiskLevel.MEDIUM,
                false, true, PermissionRequirement.SERVICE_CONTROL, 5_000, 20_000, true);
        OpsTool tool = mock(OpsTool.class);
        when(tool.definition()).thenReturn(definition);
        when(toolRegistry.findTool(TOOL_NAME)).thenReturn(Optional.of(tool));

        String actionHash = ActionHasher.hash(TOOL_NAME, ARGUMENTS, RiskLevel.MEDIUM);
        approval = new ApprovalRecord(
                "approval-1", "trace-1", "step-1", "requester-1", TOOL_NAME, ARGUMENTS,
                RiskLevel.MEDIUM, actionHash, ApprovalStatus.APPROVED, "restart", NOW.minusSeconds(30),
                NOW.plusSeconds(600), NOW.minusSeconds(10), "approver-1");
        lease = new ExecutionLease(
                "lease-1", approval.approvalId(), actionHash, TOOL_NAME, ARGUMENTS,
                NOW.minusSeconds(10), NOW.plusSeconds(300), null);
        when(actionExecutor.execute(lease.leaseId(), TOOL_NAME, ARGUMENTS)).thenReturn(
                new ApprovedActionResult(
                        lease.consume(NOW),
                        new ToolExecutionResult(TOOL_NAME, true, "ok", "", 0, 10, NOW),
                        VerificationResult.passed("test", "verified", Map.of())));
        when(approvalService.findLease(lease.leaseId())).thenReturn(Optional.of(lease.consume(NOW)));
        coordinator = new ExecutionCoordinator(
                repository, actionExecutor, approvalService, toolRegistry, auditLogService,
                Clock.fixed(NOW, ZoneOffset.UTC), "worker-1");
    }

    @Test
    void duplicateIdempotencyKeyReturnsSameTerminalExecutionWithoutExecutingToolTwice() {
        ExecutionOutcome first = coordinator.execute("request-key-1", lease, approval, TOOL_NAME, ARGUMENTS);
        ExecutionOutcome duplicate = coordinator.execute("request-key-1", lease, approval, TOOL_NAME, ARGUMENTS);

        assertThat(first.execution().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(duplicate.execution().executionId()).isEqualTo(first.execution().executionId());
        assertThat(duplicate.duplicate()).isTrue();
        verify(actionExecutor, times(1)).execute(lease.leaseId(), TOOL_NAME, ARGUMENTS);
    }

    @Test
    void rejectsArgumentsThatDoNotMatchApprovalEvenWhenIdempotencyKeyAlreadyCompleted() {
        coordinator.execute("request-key-1", lease, approval, TOOL_NAME, ARGUMENTS);

        assertThatThrownBy(() -> coordinator.execute(
                "request-key-1", lease, approval, TOOL_NAME, Map.of("serviceName", "postgresql")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("approved action hash");
        verify(actionExecutor, times(1)).execute(anyString(), anyString(), any());
    }

    @Test
    void submissionPersistsPendingWorkWithoutExecutingUntilWorkerClaimsIt() {
        ExecutionOutcome submitted = coordinator.submit("async-key-1", lease, approval, TOOL_NAME, ARGUMENTS);

        assertThat(submitted.execution().status()).isEqualTo(ExecutionStatus.PENDING);
        verify(actionExecutor, never()).execute(anyString(), anyString(), any());

        ExecutionOutcome completed = coordinator.runNextPending().orElseThrow();

        assertThat(completed.execution().executionId()).isEqualTo(submitted.execution().executionId());
        assertThat(completed.execution().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        verify(actionExecutor, times(1)).execute(lease.leaseId(), TOOL_NAME, ARGUMENTS);
    }
}

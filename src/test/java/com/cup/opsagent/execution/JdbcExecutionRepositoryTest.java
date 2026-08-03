package com.cup.opsagent.execution;

import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.approval.ExecutionLease;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolIdempotency;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("postgres")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:jdbc-execution-repository-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "ops-agent.execution.worker.enabled=false"
})
class JdbcExecutionRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-07-14T08:00:00Z");

    @Autowired
    private ExecutionRepository repository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from execution_records");
        jdbcTemplate.update("delete from execution_leases");
        jdbcTemplate.update("delete from approval_records");
        jdbcTemplate.update("delete from audit_events");
        jdbcTemplate.update("delete from audit_traces");
    }

    @Test
    void cancellationAndManualRecoveryUseCompareAndSetTransitions() {
        ExecutionRecord pending = createPending(ToolIdempotency.NON_IDEMPOTENT);

        repository.claim(pending.executionId(), "worker-1", NOW, NOW.plusSeconds(30)).orElseThrow();
        repository.markRunning(pending.executionId(), "worker-1", NOW);
        ExecutionRecord uncertain = repository.requestCancellation(
                pending.executionId(), "cancel while running", NOW.plusSeconds(1));
        assertThat(uncertain.status()).isEqualTo(ExecutionStatus.RECOVERY_REQUIRED);

        assertThatThrownBy(() -> repository.resolveRecovery(
                pending.executionId(), RecoveryResolution.CONFIRMED_CANCELLED,
                "admin-1", "premature recovery", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);

        ExecutionRecord resolved = repository.resolveRecovery(
                pending.executionId(), RecoveryResolution.CONFIRMED_CANCELLED,
                "admin-1", "remote target confirms cancellation", NOW.plusSeconds(31));
        assertThat(resolved.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(resolved.verified()).isFalse();
        assertThatThrownBy(() -> repository.resolveRecovery(
                pending.executionId(), RecoveryResolution.CONFIRMED_FAILED,
                "admin-1", "duplicate resolution", NOW.plusSeconds(32)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void pendingCancellationPreventsAWorkerClaim() {
        ExecutionRecord pending = createPending(ToolIdempotency.SAFE_RETRY);

        ExecutionRecord cancelled = repository.requestCancellation(
                pending.executionId(), "cancel before worker claim", NOW);

        assertThat(cancelled.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(repository.claim(
                pending.executionId(), "worker-1", NOW, NOW.plusSeconds(30))).isEmpty();
    }

    private ExecutionRecord createPending(ToolIdempotency idempotency) {
        Map<String, Object> arguments = Map.of("serviceName", "nginx");
        String traceId = "trace-" + java.util.UUID.randomUUID();
        ApprovalRecord approval = approvalService.requestApproval(
                traceId, "step-1", "requester-1", "restart_service", arguments,
                RiskLevel.MEDIUM, "repository test");
        ExecutionLease lease = approvalService.approve(approval.approvalId(), "approver-1");
        ExecutionRecord requested = new ExecutionRecord(
                "execution-" + java.util.UUID.randomUUID(), "key-" + java.util.UUID.randomUUID(),
                lease.leaseId(), approval.approvalId(), traceId, approval.actionHash(), approval.toolName(), arguments,
                idempotency, ExecutionStatus.PENDING, "", null, null, NOW, NOW,
                null, null, null, null, "", "", "");
        return repository.createOrGet(requested);
    }
}

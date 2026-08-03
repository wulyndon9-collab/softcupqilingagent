package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

abstract class ApprovalRepositoryContractTest {

    protected abstract ApprovalRepository repository();

    @Test
    void shouldSaveAndFindApproval() {
        ApprovalRepository repository = repository();
        ApprovalRecord approval = pendingApproval("approval-1", "nginx");

        repository.saveApproval(approval);

        assertThat(repository.findApproval("approval-1")).contains(approval);
    }

    @Test
    void shouldReturnEmptyWhenApprovalDoesNotExist() {
        assertThat(repository().findApproval("missing-approval")).isEmpty();
    }

    @Test
    void shouldOverwriteApprovalWithSameId() {
        ApprovalRepository repository = repository();
        ApprovalRecord pending = pendingApproval("approval-1", "nginx");
        ApprovalRecord rejected = pending.withStatus(ApprovalStatus.REJECTED, "admin", Instant.parse("2026-06-29T10:05:00Z"));

        repository.saveApproval(pending);
        repository.saveApproval(rejected);

        assertThat(repository.findApproval("approval-1")).contains(rejected);
    }

    @Test
    void shouldPageApprovalsGlobally() {
        ApprovalRepository repository = repository();
        repository.saveApproval(pendingApproval("approval-page-1", "one"));
        repository.saveApproval(pendingApproval("approval-page-2", "two"));
        repository.saveApproval(pendingApproval("approval-page-3", "three"));

        assertThat(repository.countApprovals()).isEqualTo(3);
        assertThat(repository.listApprovals(0, 2)).hasSize(2);
        assertThat(repository.listApprovals(2, 2)).hasSize(1);
    }

    @Test
    void shouldSaveAndFindExecutionLease() {
        ApprovalRepository repository = repository();
        ApprovalRecord approval = pendingApproval("approval-1", "nginx");
        ExecutionLease lease = lease("lease-1", approval);

        repository.saveApproval(approval);
        repository.saveLease(lease);

        assertThat(repository.findLease("lease-1")).contains(lease);
    }

    @Test
    void shouldReturnEmptyWhenLeaseDoesNotExist() {
        assertThat(repository().findLease("missing-lease")).isEmpty();
    }

    @Test
    void shouldOverwriteLeaseWithSameId() {
        ApprovalRepository repository = repository();
        ApprovalRecord approval = pendingApproval("approval-1", "nginx");
        ExecutionLease issued = lease("lease-1", approval);
        ExecutionLease consumed = issued.consume(Instant.parse("2026-06-29T10:03:00Z"));

        repository.saveApproval(approval);
        repository.saveLease(issued);
        repository.saveLease(consumed);

        assertThat(repository.findLease("lease-1")).contains(consumed);
    }

    @Test
    void shouldAtomicallyConsumeLeaseOnlyOnce() {
        ApprovalRepository repository = repository();
        ApprovalRecord approval = pendingApproval("approval-atomic", "nginx")
                .withStatus(ApprovalStatus.APPROVED, "approver-1", Instant.parse("2026-06-29T10:01:00Z"));
        ExecutionLease lease = lease("lease-atomic", approval);
        Instant consumedAt = Instant.parse("2026-06-29T10:03:00Z");
        repository.saveApproval(approval);
        repository.saveLease(lease);

        assertThat(repository.consumeLeaseAtomically(lease.leaseId(), lease.actionHash(), consumedAt))
                .get()
                .extracting(ExecutionLease::consumedAt)
                .isEqualTo(consumedAt);
        assertThat(repository.consumeLeaseAtomically(lease.leaseId(), lease.actionHash(), consumedAt.plusSeconds(1)))
                .isEmpty();
        assertThat(repository.findApproval(approval.approvalId()))
                .get()
                .extracting(ApprovalRecord::status)
                .isEqualTo(ApprovalStatus.CONSUMED);
    }

    @Test
    void shouldNotConsumeLeaseWhenHashDoesNotMatch() {
        ApprovalRepository repository = repository();
        ApprovalRecord approval = pendingApproval("approval-hash", "nginx")
                .withStatus(ApprovalStatus.APPROVED, "approver-1", Instant.parse("2026-06-29T10:01:00Z"));
        ExecutionLease lease = lease("lease-hash", approval);
        repository.saveApproval(approval);
        repository.saveLease(lease);

        assertThat(repository.consumeLeaseAtomically(lease.leaseId(), "tampered", Instant.parse("2026-06-29T10:03:00Z")))
                .isEmpty();
        assertThat(repository.findLease(lease.leaseId())).get().extracting(ExecutionLease::consumed).isEqualTo(false);
    }

    protected ApprovalRecord pendingApproval(String approvalId, String serviceName) {
        Instant now = Instant.parse("2026-06-29T10:00:00Z");
        Map<String, Object> arguments = Map.of("serviceName", serviceName);
        return new ApprovalRecord(
                approvalId,
                "trace-1",
                "step-1",
                "requester-1",
                "restart_service",
                arguments,
                RiskLevel.MEDIUM,
                ActionHasher.hash("restart_service", arguments, RiskLevel.MEDIUM),
                ApprovalStatus.PENDING,
                "requires approval",
                now,
                now.plusSeconds(900),
                null,
                ""
        );
    }

    protected ExecutionLease lease(String leaseId, ApprovalRecord approval) {
        Instant now = Instant.parse("2026-06-29T10:00:00Z");
        return new ExecutionLease(
                leaseId,
                approval.approvalId(),
                approval.actionHash(),
                approval.toolName(),
                approval.canonicalArguments(),
                now,
                now.plusSeconds(300),
                null
        );
    }
}

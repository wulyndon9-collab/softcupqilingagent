package com.cup.opsagent.approval;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Repository
@Profile("!postgres")
public class InMemoryApprovalRepository implements ApprovalRepository {

    private final Map<String, ApprovalRecord> approvals = new ConcurrentHashMap<>();
    private final Map<String, ExecutionLease> leases = new ConcurrentHashMap<>();

    @Override
    public void saveApproval(ApprovalRecord approvalRecord) {
        approvals.put(approvalRecord.approvalId(), approvalRecord);
    }

    @Override
    public Optional<ApprovalRecord> findApproval(String approvalId) {
        return Optional.ofNullable(approvals.get(approvalId));
    }

    @Override
    public List<ApprovalRecord> listApprovals(int offset, int limit) {
        return approvals.values().stream()
                .sorted(Comparator.comparing(ApprovalRecord::createdAt).reversed()
                        .thenComparing(ApprovalRecord::approvalId))
                .skip(offset)
                .limit(limit)
                .toList();
    }

    @Override
    public long countApprovals() {
        return approvals.size();
    }

    @Override
    public long countApprovals(ApprovalStatus status) {
        return approvals.values().stream()
                .filter(approval -> approval.status() == status)
                .count();
    }

    @Override
    public long countHighRiskPendingApprovals() {
        return approvals.values().stream()
                .filter(approval -> approval.status() == ApprovalStatus.PENDING)
                .filter(approval -> approval.riskLevel() == com.cup.opsagent.tool.core.RiskLevel.HIGH
                        || approval.riskLevel() == com.cup.opsagent.tool.core.RiskLevel.CRITICAL)
                .count();
    }

    @Override
    public void saveLease(ExecutionLease executionLease) {
        leases.put(executionLease.leaseId(), executionLease);
    }

    @Override
    public Optional<ExecutionLease> findLease(String leaseId) {
        return Optional.ofNullable(leases.get(leaseId));
    }

    @Override
    public Optional<ExecutionLease> findLeaseByApproval(String approvalId) {
        return leases.values().stream()
                .filter(lease -> lease.approvalId().equals(approvalId))
                .findFirst();
    }

    @Override
    public Optional<ExecutionLease> consumeLeaseAtomically(
            String leaseId, String expectedActionHash, Instant consumedAt) {
        ExecutionLease[] consumed = new ExecutionLease[1];
        leases.compute(leaseId, (ignored, current) -> {
            if (current == null
                    || current.consumed()
                    || current.expiredAt(consumedAt)
                    || !current.actionHash().equals(expectedActionHash)) {
                return current;
            }
            consumed[0] = current.consume(consumedAt);
            boolean[] approvalUpdated = new boolean[1];
            approvals.computeIfPresent(current.approvalId(), (approvalId, approval) -> {
                if (approval.status() != ApprovalStatus.APPROVED) {
                    consumed[0] = null;
                    return approval;
                }
                approvalUpdated[0] = true;
                return approval.withStatus(ApprovalStatus.CONSUMED, approval.decidedBy(), consumedAt);
            });
            if (!approvalUpdated[0]) {
                consumed[0] = null;
                return current;
            }
            return consumed[0];
        });
        return Optional.ofNullable(consumed[0]);
    }

    @Override
    public Optional<ExecutionLease> approveAtomically(
            String approvalId,
            String approver,
            Instant decidedAt,
            ExecutionLease executionLease
    ) {
        ExecutionLease[] issued = new ExecutionLease[1];
        approvals.computeIfPresent(approvalId, (ignored, current) -> {
            if (current.status() != ApprovalStatus.PENDING) {
                return current;
            }
            if (!decidedAt.isBefore(current.expiresAt())) {
                return current.withStatus(ApprovalStatus.EXPIRED, approver, decidedAt);
            }
            if (!executionLease.approvalId().equals(approvalId)
                    || !executionLease.actionHash().equals(current.actionHash())) {
                throw new IllegalArgumentException("execution lease does not match approval");
            }
            leases.put(executionLease.leaseId(), executionLease);
            issued[0] = executionLease;
            return current.withStatus(ApprovalStatus.APPROVED, approver, decidedAt);
        });
        return Optional.ofNullable(issued[0]);
    }

    @Override
    public Optional<ApprovalRecord> rejectAtomically(String approvalId, String approver, Instant decidedAt) {
        ApprovalRecord[] rejected = new ApprovalRecord[1];
        approvals.computeIfPresent(approvalId, (ignored, current) -> {
            if (current.status() != ApprovalStatus.PENDING) {
                return current;
            }
            if (!decidedAt.isBefore(current.expiresAt())) {
                return current.withStatus(ApprovalStatus.EXPIRED, approver, decidedAt);
            }
            rejected[0] = current.withStatus(ApprovalStatus.REJECTED, approver, decidedAt);
            return rejected[0];
        });
        return Optional.ofNullable(rejected[0]);
    }

}

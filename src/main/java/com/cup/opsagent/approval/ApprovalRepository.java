package com.cup.opsagent.approval;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ApprovalRepository {

    void saveApproval(ApprovalRecord approvalRecord);

    Optional<ApprovalRecord> findApproval(String approvalId);

    List<ApprovalRecord> listApprovals(int offset, int limit);

    long countApprovals();

    long countApprovals(ApprovalStatus status);

    long countHighRiskPendingApprovals();

    default List<ApprovalRecord> listApprovals() {
        return listApprovals(0, 1_000);
    }

    void saveLease(ExecutionLease executionLease);

    Optional<ExecutionLease> findLease(String leaseId);

    Optional<ExecutionLease> findLeaseByApproval(String approvalId);

    Optional<ExecutionLease> consumeLeaseAtomically(
            String leaseId, String expectedActionHash, Instant consumedAt);

    Optional<ExecutionLease> approveAtomically(
            String approvalId,
            String approver,
            Instant decidedAt,
            ExecutionLease executionLease
    );

    Optional<ApprovalRecord> rejectAtomically(String approvalId, String approver, Instant decidedAt);
}

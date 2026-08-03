package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.observability.OpsMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ApprovalService {

    private static final Duration DEFAULT_APPROVAL_TTL = Duration.ofMinutes(15);
    // The executor may need to complete an out-of-band, privileged host prompt after approval.
    // Keep the approval lease short-lived, but long enough to switch to the executor identity
    // and complete the hand-off without encouraging repeated approvals.
    private static final Duration DEFAULT_LEASE_TTL = Duration.ofMinutes(10);

    private final ApprovalRepository approvalRepository;
    private final Clock clock;
    private final AuditLogService auditLogService;
    private final OpsMetrics metrics;

    @Autowired
    public ApprovalService(
            ApprovalRepository approvalRepository,
            AuditLogService auditLogService,
            OpsMetrics metrics
    ) {
        this(approvalRepository, Clock.systemUTC(), auditLogService, metrics);
    }

    public ApprovalService(ApprovalRepository approvalRepository) {
        this(approvalRepository, Clock.systemUTC(), null, OpsMetrics.NOOP);
    }

    ApprovalService(Clock clock) {
        this(new InMemoryApprovalRepository(), clock, null, OpsMetrics.NOOP);
    }

    ApprovalService(ApprovalRepository approvalRepository, Clock clock) {
        this(approvalRepository, clock, null, OpsMetrics.NOOP);
    }

    ApprovalService(ApprovalRepository approvalRepository, Clock clock, AuditLogService auditLogService) {
        this(approvalRepository, clock, auditLogService, OpsMetrics.NOOP);
    }

    ApprovalService(
            ApprovalRepository approvalRepository,
            Clock clock,
            AuditLogService auditLogService,
            OpsMetrics metrics
    ) {
        this.approvalRepository = approvalRepository == null ? new InMemoryApprovalRepository() : approvalRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.auditLogService = auditLogService;
        this.metrics = metrics == null ? OpsMetrics.NOOP : metrics;
    }

    public ApprovalRecord requestApproval(
            String traceId,
            String stepId,
            String requesterId,
            String toolName,
            Map<String, Object> arguments,
            RiskLevel riskLevel,
            String reason
    ) {
        if (auditLogService != null) {
            auditLogService.ensureTrace(traceId, "approval workflow");
        }
        Instant now = clock.instant();
        Map<String, Object> canonicalArguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        String actionHash = ActionHasher.hash(toolName, canonicalArguments, riskLevel);
        ApprovalRecord record = new ApprovalRecord(
                UUID.randomUUID().toString(),
                traceId,
                stepId,
                requesterId,
                toolName,
                canonicalArguments,
                riskLevel,
                actionHash,
                ApprovalStatus.PENDING,
                reason,
                now,
                now.plus(DEFAULT_APPROVAL_TTL),
                null,
                ""
        );
        approvalRepository.saveApproval(record);
        metrics.approvalRequested();
        return record;
    }

    @Transactional
    public ExecutionLease approve(String approvalId, String approver) {
        try {
            ApprovalRecord record = currentApproval(approvalId);
            Instant now = clock.instant();
            ExecutionLease lease = new ExecutionLease(
                    UUID.randomUUID().toString(),
                    approvalId,
                    record.actionHash(),
                    record.toolName(),
                    record.canonicalArguments(),
                    now,
                    now.plus(DEFAULT_LEASE_TTL),
                    null
            );
            ExecutionLease approved = approvalRepository.approveAtomically(approvalId, approver, now, lease)
                    .orElseThrow(() -> approvalDecisionFailure(approvalId, now));
            metrics.approvalDecision("approve", "success");
            return approved;
        } catch (RuntimeException exception) {
            metrics.approvalDecision("approve", "conflict");
            throw exception;
        }
    }

    @Transactional
    public ApprovalRecord reject(String approvalId, String approver) {
        try {
            currentApproval(approvalId);
            Instant now = clock.instant();
            ApprovalRecord rejected = approvalRepository.rejectAtomically(approvalId, approver, now)
                    .orElseThrow(() -> approvalDecisionFailure(approvalId, now));
            metrics.approvalDecision("reject", "success");
            return rejected;
        } catch (RuntimeException exception) {
            metrics.approvalDecision("reject", "conflict");
            throw exception;
        }
    }

    @Transactional
    public ExecutionLease consumeLease(String leaseId, String toolName, Map<String, Object> arguments, RiskLevel riskLevel) {
        try {
            ExecutionLease lease = currentLease(leaseId);
            Instant now = clock.instant();
            if (lease.consumed()) {
                throw new IllegalStateException("execution lease has already been consumed");
            }
            if (lease.expiredAt(now)) {
                throw new IllegalStateException("execution lease has expired");
            }
            String actionHash = ActionHasher.hash(toolName, arguments, riskLevel);
            if (!lease.actionHash().equals(actionHash)) {
                throw new IllegalStateException("execution lease action hash mismatch");
            }
            ApprovalRecord approval = currentApproval(lease.approvalId());
            if (approval.status() != ApprovalStatus.APPROVED) {
                throw new IllegalStateException("approval is not approved: " + approval.status());
            }
            ExecutionLease consumed = approvalRepository.consumeLeaseAtomically(leaseId, actionHash, now)
                    .orElseThrow(() -> leaseConsumptionFailure(leaseId, now));
            metrics.leaseConsumption("success");
            return consumed;
        } catch (RuntimeException exception) {
            metrics.leaseConsumption("conflict");
            throw exception;
        }
    }

    public Optional<ApprovalRecord> findApproval(String approvalId) {
        return approvalRepository.findApproval(approvalId);
    }

    public List<ApprovalRecord> listApprovals() {
        return approvalRepository.listApprovals();
    }

    public List<ApprovalRecord> listApprovals(int offset, int limit) {
        return approvalRepository.listApprovals(offset, limit);
    }

    public long countApprovals() {
        return approvalRepository.countApprovals();
    }

    public long countApprovals(ApprovalStatus status) {
        return approvalRepository.countApprovals(status);
    }

    public long countHighRiskPendingApprovals() {
        return approvalRepository.countHighRiskPendingApprovals();
    }

    public Optional<ExecutionLease> findLease(String leaseId) {
        return approvalRepository.findLease(leaseId);
    }

    public Optional<ExecutionLease> findLeaseByApproval(String approvalId) {
        return approvalRepository.findLeaseByApproval(approvalId);
    }

    private IllegalStateException leaseConsumptionFailure(String leaseId, Instant now) {
        ExecutionLease current = currentLease(leaseId);
        if (current.consumed()) {
            return new IllegalStateException("execution lease has already been consumed");
        }
        if (current.expiredAt(now)) {
            return new IllegalStateException("execution lease has expired");
        }
        return new IllegalStateException("execution lease could not be consumed atomically");
    }

    private IllegalStateException approvalDecisionFailure(String approvalId, Instant now) {
        ApprovalRecord current = currentApproval(approvalId);
        if (!now.isBefore(current.expiresAt()) || current.status() == ApprovalStatus.EXPIRED) {
            return new IllegalStateException("approval has expired");
        }
        return new IllegalStateException("approval is not pending: " + current.status());
    }

    private ApprovalRecord currentApproval(String approvalId) {
        if (approvalId == null || approvalId.isBlank()) {
            throw new IllegalArgumentException("approvalId must not be blank");
        }
        return approvalRepository.findApproval(approvalId)
                .orElseThrow(() -> new java.util.NoSuchElementException("approval not found: " + approvalId));
    }

    private ExecutionLease currentLease(String leaseId) {
        if (leaseId == null || leaseId.isBlank()) {
            throw new IllegalArgumentException("leaseId must not be blank");
        }
        return approvalRepository.findLease(leaseId)
                .orElseThrow(() -> new java.util.NoSuchElementException("execution lease not found: " + leaseId));
    }
}

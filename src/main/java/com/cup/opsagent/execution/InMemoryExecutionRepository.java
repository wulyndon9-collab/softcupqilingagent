package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolIdempotency;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Repository
@Profile("!postgres")
public class InMemoryExecutionRepository implements ExecutionRepository {

    private final Map<String, ExecutionRecord> records = new HashMap<>();
    private final Map<String, String> idempotencyIndex = new HashMap<>();
    private final Map<String, String> leaseIndex = new HashMap<>();

    @Override
    public synchronized ExecutionRecord createOrGet(ExecutionRecord requested) {
        String existingId = idempotencyIndex.get(requested.idempotencyKey());
        if (existingId == null) {
            existingId = leaseIndex.get(requested.leaseId());
        }
        if (existingId != null) {
            return records.get(existingId);
        }
        records.put(requested.executionId(), requested);
        idempotencyIndex.put(requested.idempotencyKey(), requested.executionId());
        leaseIndex.put(requested.leaseId(), requested.executionId());
        return requested;
    }

    @Override
    public synchronized Optional<ExecutionRecord> findById(String executionId) {
        return Optional.ofNullable(records.get(executionId));
    }

    @Override
    public synchronized Optional<ExecutionRecord> findByIdempotencyKey(String idempotencyKey) {
        return Optional.ofNullable(idempotencyIndex.get(idempotencyKey)).map(records::get);
    }

    @Override
    public synchronized Optional<ExecutionRecord> claim(
            String executionId,
            String workerId,
            Instant now,
            Instant lockExpiresAt
    ) {
        ExecutionRecord current = records.get(executionId);
        if (current == null || current.status() != ExecutionStatus.PENDING) {
            return Optional.empty();
        }
        ExecutionRecord claimed = state(current, ExecutionStatus.CLAIMED, workerId, lockExpiresAt, now,
                current.startedAt(), current.completedAt(), null, null, "", "", "");
        records.put(executionId, claimed);
        return Optional.of(claimed);
    }

    @Override
    public synchronized Optional<ExecutionRecord> claimNext(String workerId, Instant now, Instant lockExpiresAt) {
        return records.values().stream()
                .filter(record -> record.status() == ExecutionStatus.PENDING)
                .sorted(Comparator.comparing(ExecutionRecord::createdAt).thenComparing(ExecutionRecord::executionId))
                .findFirst()
                .flatMap(record -> claim(record.executionId(), workerId, now, lockExpiresAt));
    }

    @Override
    public synchronized ExecutionRecord markRunning(String executionId, String workerId, Instant now) {
        ExecutionRecord current = owned(executionId, workerId, ExecutionStatus.CLAIMED);
        ExecutionRecord running = state(current, ExecutionStatus.RUNNING, workerId, current.lockExpiresAt(), now,
                now, null, null, null, "", "", "");
        records.put(executionId, running);
        return running;
    }

    @Override
    public synchronized boolean heartbeat(
            String executionId,
            String workerId,
            Instant now,
            Instant lockExpiresAt
    ) {
        ExecutionRecord current = records.get(executionId);
        if (current == null || current.status() != ExecutionStatus.RUNNING || !current.workerId().equals(workerId)) {
            return false;
        }
        records.put(executionId, state(current, current.status(), workerId, lockExpiresAt, now,
                current.startedAt(), null, null, null, "", "", ""));
        return true;
    }

    @Override
    public synchronized ExecutionRecord complete(
            String executionId,
            String workerId,
            ExecutionStatus terminalStatus,
            boolean executionSuccess,
            boolean verified,
            String failureCode,
            String verificationReason,
            Instant completedAt
    ) {
        if (!terminalStatus.terminal() || terminalStatus == ExecutionStatus.RECOVERY_REQUIRED) {
            throw new IllegalArgumentException("completion requires a non-recovery terminal status");
        }
        ExecutionRecord current = owned(executionId, workerId, ExecutionStatus.RUNNING);
        ExecutionRecord completed = state(current, terminalStatus, workerId, null, completedAt,
                current.startedAt(), completedAt, executionSuccess, verified, failureCode, verificationReason, "");
        records.put(executionId, completed);
        return completed;
    }

    @Override
    public synchronized ExecutionRecord markRecoveryRequired(
            String executionId,
            String workerId,
            String reason,
            Instant now
    ) {
        ExecutionRecord current = records.get(executionId);
        if (current == null || current.status().terminal()) {
            throw new IllegalStateException("execution is not recoverable");
        }
        if (!current.workerId().isBlank() && !current.workerId().equals(workerId)) {
            throw new IllegalStateException("execution is owned by another worker");
        }
        ExecutionRecord recovery = state(current, ExecutionStatus.RECOVERY_REQUIRED, workerId, null, now,
                current.startedAt(), now, null, null, "", "", reason);
        records.put(executionId, recovery);
        return recovery;
    }

    @Override
    public synchronized ExecutionRecord requestCancellation(
            String executionId,
            String reason,
            Instant now
    ) {
        ExecutionRecord current = record(executionId);
        if (current.status().terminal()) {
            return current;
        }
        ExecutionStatus next = current.status() == ExecutionStatus.RUNNING
                ? ExecutionStatus.RECOVERY_REQUIRED
                : ExecutionStatus.CANCELLED;
        String recoveryReason = next == ExecutionStatus.RECOVERY_REQUIRED ? reason : "";
        Instant retainedLock = next == ExecutionStatus.RECOVERY_REQUIRED ? current.lockExpiresAt() : null;
        ExecutionRecord cancelled = state(current, next, current.workerId(), retainedLock, now,
                current.startedAt(), now, false, false, "CANCELLED", reason, recoveryReason);
        records.put(executionId, cancelled);
        return cancelled;
    }

    @Override
    public synchronized ExecutionRecord resolveRecovery(
            String executionId,
            RecoveryResolution resolution,
            String resolvedBy,
            String reason,
            Instant now
    ) {
        ExecutionRecord current = record(executionId);
        if (current.status() != ExecutionStatus.RECOVERY_REQUIRED) {
            throw new IllegalStateException("execution is not awaiting recovery");
        }
        if (current.lockExpiresAt() != null && current.lockExpiresAt().isAfter(now)) {
            throw new IllegalStateException("execution recovery quarantine has not expired");
        }
        String recoveryEvidence = "resolution=" + resolution.name() + "; resolvedBy=" + resolvedBy + "; reason=" + reason;
        ExecutionRecord resolved = state(current, resolution.status(), current.workerId(), null, now,
                current.startedAt(), now, resolution.executionSuccess(), false, "MANUAL_RECOVERY",
                "manual recovery resolution; deterministic verification was not rerun", recoveryEvidence);
        records.put(executionId, resolved);
        return resolved;
    }

    @Override
    public synchronized int recoverExpired(Instant now, Duration retryDelay) {
        int recovered = 0;
        for (ExecutionRecord current : java.util.List.copyOf(records.values())) {
            if ((current.status() == ExecutionStatus.CLAIMED || current.status() == ExecutionStatus.RUNNING)
                    && current.lockExpiresAt() != null
                    && !current.lockExpiresAt().isAfter(now)) {
                ExecutionStatus next = current.idempotency() == ToolIdempotency.NON_IDEMPOTENT
                        ? ExecutionStatus.RECOVERY_REQUIRED
                        : ExecutionStatus.PENDING;
                String reason = next == ExecutionStatus.RECOVERY_REQUIRED
                        ? "worker lock expired after a potentially irreversible operation"
                        : "";
                records.put(current.executionId(), state(current, next, "", null, now,
                        current.startedAt(), next.terminal() ? now : null, null, null, "", "", reason));
                recovered++;
            }
        }
        return recovered;
    }

    @Override
    public synchronized long countByStatus(ExecutionStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        return records.values().stream().filter(record -> record.status() == status).count();
    }

    private ExecutionRecord owned(String executionId, String workerId, ExecutionStatus expectedStatus) {
        ExecutionRecord current = records.get(executionId);
        if (current == null || current.status() != expectedStatus || !current.workerId().equals(workerId)) {
            throw new IllegalStateException("execution state or worker ownership changed");
        }
        return current;
    }

    private ExecutionRecord record(String executionId) {
        ExecutionRecord current = records.get(executionId);
        if (current == null) {
            throw new java.util.NoSuchElementException("execution not found");
        }
        return current;
    }

    private ExecutionRecord state(
            ExecutionRecord current,
            ExecutionStatus status,
            String workerId,
            Instant lockExpiresAt,
            Instant updatedAt,
            Instant startedAt,
            Instant completedAt,
            Boolean executionSuccess,
            Boolean verified,
            String failureCode,
            String verificationReason,
            String recoveryReason
    ) {
        return new ExecutionRecord(
                current.executionId(), current.idempotencyKey(), current.leaseId(), current.approvalId(),
                current.traceId(), current.actionHash(), current.toolName(), current.arguments(), current.idempotency(),
                status, workerId, lockExpiresAt, updatedAt, current.createdAt(), updatedAt, startedAt, completedAt,
                executionSuccess, verified, failureCode, verificationReason, recoveryReason
        );
    }
}

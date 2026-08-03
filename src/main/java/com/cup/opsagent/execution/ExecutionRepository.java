package com.cup.opsagent.execution;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public interface ExecutionRepository {

    ExecutionRecord createOrGet(ExecutionRecord requested);

    Optional<ExecutionRecord> findById(String executionId);

    Optional<ExecutionRecord> findByIdempotencyKey(String idempotencyKey);

    Optional<ExecutionRecord> claim(String executionId, String workerId, Instant now, Instant lockExpiresAt);

    Optional<ExecutionRecord> claimNext(String workerId, Instant now, Instant lockExpiresAt);

    ExecutionRecord markRunning(String executionId, String workerId, Instant now);

    boolean heartbeat(String executionId, String workerId, Instant now, Instant lockExpiresAt);

    ExecutionRecord complete(
            String executionId,
            String workerId,
            ExecutionStatus terminalStatus,
            boolean executionSuccess,
            boolean verified,
            String failureCode,
            String verificationReason,
            Instant completedAt
    );

    ExecutionRecord markRecoveryRequired(
            String executionId,
            String workerId,
            String reason,
            Instant now
    );

    ExecutionRecord requestCancellation(String executionId, String reason, Instant now);

    ExecutionRecord resolveRecovery(
            String executionId,
            RecoveryResolution resolution,
            String resolvedBy,
            String reason,
            Instant now
    );

    int recoverExpired(Instant now, Duration retryDelay);

    long countByStatus(ExecutionStatus status);
}

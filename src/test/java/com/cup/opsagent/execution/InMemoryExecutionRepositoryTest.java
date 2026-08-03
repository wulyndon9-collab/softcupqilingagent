package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolIdempotency;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryExecutionRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-07-14T05:00:00Z");

    @Test
    void duplicateIdempotencyKeyReturnsOriginalExecution() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        ExecutionRecord original = pending("execution-1", "key-1", "lease-1", ToolIdempotency.NON_IDEMPOTENT);
        ExecutionRecord duplicate = pending("execution-2", "key-1", "lease-2", ToolIdempotency.NON_IDEMPOTENT);

        assertThat(repository.createOrGet(original)).isEqualTo(original);
        assertThat(repository.createOrGet(duplicate)).isEqualTo(original);
        assertThat(repository.findById("execution-2")).isEmpty();
    }

    @Test
    void onlyOneWorkerCanClaimExecution() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        ExecutionRecord requested = repository.createOrGet(
                pending("execution-1", "key-1", "lease-1", ToolIdempotency.NON_IDEMPOTENT));

        assertThat(repository.claim(requested.executionId(), "worker-1", NOW, NOW.plusSeconds(30))).isPresent();
        assertThat(repository.claim(requested.executionId(), "worker-2", NOW, NOW.plusSeconds(30))).isEmpty();
    }

    @Test
    void countsPersistedExecutionsByStatus() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        repository.createOrGet(pending("execution-1", "key-1", "lease-1", ToolIdempotency.SAFE_RETRY));
        repository.createOrGet(pending("execution-2", "key-2", "lease-2", ToolIdempotency.SAFE_RETRY));
        repository.claim("execution-2", "worker-1", NOW, NOW.plusSeconds(30));

        assertThat(repository.countByStatus(ExecutionStatus.PENDING)).isEqualTo(1);
        assertThat(repository.countByStatus(ExecutionStatus.CLAIMED)).isEqualTo(1);
        assertThat(repository.countByStatus(ExecutionStatus.SUCCEEDED)).isZero();
        assertThatThrownBy(() -> repository.countByStatus(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void expiredNonIdempotentWorkRequiresManualRecoveryWhileSafeWorkCanBeRequeued() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        ExecutionRecord unsafe = repository.createOrGet(
                pending("execution-unsafe", "key-unsafe", "lease-unsafe", ToolIdempotency.NON_IDEMPOTENT));
        ExecutionRecord safe = repository.createOrGet(
                pending("execution-safe", "key-safe", "lease-safe", ToolIdempotency.SAFE_RETRY));
        repository.claim(unsafe.executionId(), "worker-1", NOW, NOW.plusSeconds(1));
        repository.claim(safe.executionId(), "worker-1", NOW, NOW.plusSeconds(1));

        assertThat(repository.recoverExpired(NOW.plusSeconds(2), Duration.ofSeconds(5))).isEqualTo(2);
        assertThat(repository.findById(unsafe.executionId())).get()
                .extracting(ExecutionRecord::status)
                .isEqualTo(ExecutionStatus.RECOVERY_REQUIRED);
        assertThat(repository.findById(safe.executionId())).get()
                .extracting(ExecutionRecord::status)
                .isEqualTo(ExecutionStatus.PENDING);
    }

    @Test
    void cancellationIsAtomicAndRunningWorkRequiresRecoveryConfirmation() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        ExecutionRecord pending = repository.createOrGet(
                pending("execution-pending", "key-pending", "lease-pending", ToolIdempotency.SAFE_RETRY));
        ExecutionRecord running = repository.createOrGet(
                pending("execution-running", "key-running", "lease-running", ToolIdempotency.NON_IDEMPOTENT));

        ExecutionRecord cancelled = repository.requestCancellation(
                pending.executionId(), "operator cancelled before claim", NOW);
        assertThat(cancelled.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(repository.claim(pending.executionId(), "worker-1", NOW, NOW.plusSeconds(30))).isEmpty();

        repository.claim(running.executionId(), "worker-1", NOW, NOW.plusSeconds(30));
        repository.markRunning(running.executionId(), "worker-1", NOW);
        ExecutionRecord uncertain = repository.requestCancellation(
                running.executionId(), "operator cancelled during execution", NOW.plusSeconds(1));
        assertThat(uncertain.status()).isEqualTo(ExecutionStatus.RECOVERY_REQUIRED);

        assertThatThrownBy(() -> repository.resolveRecovery(
                running.executionId(), RecoveryResolution.CONFIRMED_FAILED,
                "admin-1", "premature resolution", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("quarantine");

        ExecutionRecord resolved = repository.resolveRecovery(
                running.executionId(), RecoveryResolution.CONFIRMED_FAILED,
                "admin-1", "external system confirms no change", NOW.plusSeconds(31));
        assertThat(resolved.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(resolved.verified()).isFalse();
        assertThat(resolved.recoveryReason()).contains("admin-1", "CONFIRMED_FAILED");
    }

    private ExecutionRecord pending(String executionId, String key, String leaseId, ToolIdempotency idempotency) {
        return new ExecutionRecord(
                executionId, key, leaseId, "approval-1", "trace-1",
                "a".repeat(64), "restart_service", Map.of("serviceName", "nginx"), idempotency,
                ExecutionStatus.PENDING, "", null, null, NOW, NOW, null, null,
                null, null, "", "", ""
        );
    }
}

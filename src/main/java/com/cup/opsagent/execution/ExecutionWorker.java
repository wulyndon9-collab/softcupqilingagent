package com.cup.opsagent.execution;

import com.cup.opsagent.observability.ExecutionWorkerHealthIndicator;
import com.cup.opsagent.observability.OpsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        prefix = "ops-agent.execution.worker",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ExecutionWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExecutionWorker.class);

    private final ExecutionCoordinator coordinator;
    private final OpsMetrics metrics;
    private final ExecutionWorkerHealthIndicator health;

    public ExecutionWorker(
            ExecutionCoordinator coordinator,
            OpsMetrics metrics,
            ExecutionWorkerHealthIndicator health
    ) {
        this.coordinator = coordinator;
        this.metrics = metrics;
        this.health = health;
    }

    @Scheduled(
            fixedDelayString = "${ops-agent.execution.worker.poll-ms:1000}",
            initialDelayString = "${ops-agent.execution.worker.initial-delay-ms:1000}"
    )
    public void processNext() {
        try {
            coordinator.runNextPending();
            metrics.workerCycle("poll", "success", 0);
            health.success("poll");
        } catch (RuntimeException exception) {
            metrics.workerCycle("poll", "failure", 0);
            health.failure();
            LOGGER.error("execution worker cycle failed; inspect the execution and audit records");
        }
    }

    @Scheduled(
            fixedDelayString = "${ops-agent.execution.recovery-scan-ms:30000}",
            initialDelayString = "${ops-agent.execution.recovery-scan-initial-delay-ms:30000}"
    )
    public void recoverExpiredLocks() {
        try {
            int recovered = coordinator.recoverExpiredWorkerLocks();
            metrics.workerCycle("recovery_scan", "success", recovered);
            health.success("recovery_scan");
        } catch (RuntimeException exception) {
            metrics.workerCycle("recovery_scan", "failure", 0);
            health.failure();
            LOGGER.error("execution recovery scan failed; database state was not assumed to be safe");
        }
    }
}

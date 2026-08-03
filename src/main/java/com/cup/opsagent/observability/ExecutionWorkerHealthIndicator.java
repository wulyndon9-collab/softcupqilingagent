package com.cup.opsagent.observability;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

@Component("executionWorkerHealth")
@ConditionalOnProperty(
        prefix = "ops-agent.execution.worker",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public final class ExecutionWorkerHealthIndicator implements HealthIndicator {

    private static final int FAILURE_THRESHOLD = 3;

    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile Instant lastPollSuccess;
    private volatile Instant lastRecoveryScanSuccess;
    private volatile Instant lastFailure;

    public void success(String cycle) {
        consecutiveFailures.set(0);
        if ("recovery_scan".equals(cycle)) {
            lastRecoveryScanSuccess = Instant.now();
        } else {
            lastPollSuccess = Instant.now();
        }
    }

    public void failure() {
        consecutiveFailures.incrementAndGet();
        lastFailure = Instant.now();
    }

    @Override
    public Health health() {
        int failures = consecutiveFailures.get();
        Health.Builder builder = failures >= FAILURE_THRESHOLD ? Health.down() : Health.up();
        builder.withDetail("state", lastPollSuccess == null ? "STARTING" : failures == 0 ? "RUNNING" : "DEGRADED")
                .withDetail("consecutiveFailures", failures);
        if (lastPollSuccess != null) {
            builder.withDetail("lastPollSuccess", lastPollSuccess.toString());
        }
        if (lastRecoveryScanSuccess != null) {
            builder.withDetail("lastRecoveryScanSuccess", lastRecoveryScanSuccess.toString());
        }
        if (lastFailure != null) {
            builder.withDetail("lastFailure", lastFailure.toString());
        }
        return builder.build();
    }
}

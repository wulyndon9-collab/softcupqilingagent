package com.cup.opsagent.audit;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

@Component("auditAnchorPublisherHealth")
@ConditionalOnProperty(
        prefix = "ops-agent.audit.anchor.worker",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public final class AuditAnchorPublisherHealthIndicator implements HealthIndicator {

    private static final int FAILURE_THRESHOLD = 3;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile Instant lastSuccess;
    private volatile Instant lastFailure;

    public void success() {
        consecutiveFailures.set(0);
        lastSuccess = Instant.now();
    }

    public void failure() {
        consecutiveFailures.incrementAndGet();
        lastFailure = Instant.now();
    }

    @Override
    public Health health() {
        int failures = consecutiveFailures.get();
        Health.Builder builder = failures >= FAILURE_THRESHOLD ? Health.down() : Health.up();
        builder.withDetail("state", lastSuccess == null ? "STARTING" : failures == 0 ? "RUNNING" : "DEGRADED")
                .withDetail("consecutiveFailures", failures);
        if (lastSuccess != null) {
            builder.withDetail("lastSuccess", lastSuccess.toString());
        }
        if (lastFailure != null) {
            builder.withDetail("lastFailure", lastFailure.toString());
        }
        return builder.build();
    }
}

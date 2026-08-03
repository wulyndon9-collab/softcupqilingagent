package com.cup.opsagent.audit;

import com.cup.opsagent.observability.OpsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        prefix = "ops-agent.audit.anchor.worker",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class AuditAnchorWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditAnchorWorker.class);
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    private final AuditAnchorOutboxRepository outbox;
    private final AuditAnchorPublisher publisher;
    private final AuditAnchorPublisherHealthIndicator health;
    private final OpsMetrics metrics;
    private final int batchSize;
    private final String workerId;

    @Autowired
    public AuditAnchorWorker(
            AuditAnchorOutboxRepository outbox,
            AuditAnchorPublisher publisher,
            AuditAnchorPublisherHealthIndicator health,
            OpsMetrics metrics,
            @Value("${ops-agent.audit.anchor.worker.batch-size:20}") int batchSize
    ) {
        this(outbox, publisher, health, metrics, batchSize,
                ManagementFactory.getRuntimeMXBean().getName() + "-anchor-" + UUID.randomUUID());
    }

    AuditAnchorWorker(
            AuditAnchorOutboxRepository outbox,
            AuditAnchorPublisher publisher,
            AuditAnchorPublisherHealthIndicator health,
            OpsMetrics metrics,
            int batchSize,
            String workerId
    ) {
        if (batchSize <= 0 || batchSize > 1_000) {
            throw new IllegalArgumentException("audit anchor batch size must be between 1 and 1000");
        }
        this.outbox = outbox;
        this.publisher = publisher;
        this.health = health;
        this.metrics = metrics == null ? OpsMetrics.NOOP : metrics;
        this.batchSize = batchSize;
        this.workerId = workerId;
    }

    @Scheduled(
            fixedDelayString = "${ops-agent.audit.anchor.worker.poll-ms:1000}",
            initialDelayString = "${ops-agent.audit.anchor.worker.initial-delay-ms:1000}"
    )
    public void publishPending() {
        for (int index = 0; index < batchSize; index++) {
            Instant now = Instant.now();
            Optional<AuditAnchorOutboxEntry> claimed;
            try {
                claimed = outbox.claimNext(workerId, now, now.plus(LOCK_TTL));
            } catch (RuntimeException exception) {
                failure();
                return;
            }
            if (claimed.isEmpty()) {
                return;
            }
            AuditAnchorOutboxEntry entry = claimed.orElseThrow();
            try {
                publisher.publish(entry.anchor());
                outbox.markPublished(entry, workerId, Instant.now());
                metrics.auditAnchor("success");
                health.success();
            } catch (RuntimeException exception) {
                try {
                    outbox.release(entry, workerId, "PUBLISH_FAILED", retryAt(entry.attemptCount(), Instant.now()));
                } catch (RuntimeException releaseFailure) {
                    LOGGER.error("audit anchor outbox release failed; claim expiry will make it recoverable");
                }
                failure();
            }
        }
    }

    private Instant retryAt(int attempts, Instant now) {
        long delaySeconds = Math.min(300L, 1L << Math.min(attempts + 1, 8));
        return now.plusSeconds(delaySeconds);
    }

    private void failure() {
        metrics.auditAnchor("failure");
        health.failure();
        LOGGER.error("audit anchor publication failed; evidence remains in the durable outbox");
    }
}

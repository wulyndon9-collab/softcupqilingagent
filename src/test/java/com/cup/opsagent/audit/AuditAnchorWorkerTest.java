package com.cup.opsagent.audit;

import com.cup.opsagent.observability.OpsMetrics;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuditAnchorWorkerTest {

    @Test
    void publishesPrivacyReducedIdempotentEvidenceAndMarksOutboxComplete() {
        InMemoryAuditAnchorOutboxRepository outbox = new InMemoryAuditAnchorOutboxRepository();
        AuditEvent source = event(1);
        outbox.enqueue(source, Instant.now());
        InMemoryAuditAnchorPublisher publisher = new InMemoryAuditAnchorPublisher(10);
        AuditAnchorPublisherHealthIndicator health = new AuditAnchorPublisherHealthIndicator();
        OpsMetrics metrics = mock(OpsMetrics.class);
        AuditAnchorWorker worker = new AuditAnchorWorker(outbox, publisher, health, metrics, 10, "worker-1");

        worker.publishPending();

        assertThat(outbox.pendingCount()).isZero();
        assertThat(publisher.size()).isEqualTo(1);
        assertThat(publisher.find("missing")).isEmpty();
        assertThat(health.health().getDetails()).containsEntry("state", "RUNNING");
        verify(metrics).auditAnchor("success");

        // The published record has only hashed references; raw identifiers are not fields in the contract.
        AuditAnchor expected = AuditAnchor.from(
                source.traceId(), source.sequence(), source.eventHash(), source.keyId(), source.eventTime());
        AuditAnchor published = publisher.find(expected.anchorId()).orElseThrow();
        assertThat(published.toString()).doesNotContain("trace-sensitive");
        assertThat(published.traceReference()).matches("[0-9a-f]{64}");
    }

    @Test
    void failedPublicationRemainsPendingAndIsBackedOff() {
        InMemoryAuditAnchorOutboxRepository outbox = new InMemoryAuditAnchorOutboxRepository();
        outbox.enqueue(event(1), Instant.now());
        AuditAnchorPublisher publisher = ignored -> { throw new IllegalStateException("token=do-not-log"); };
        AuditAnchorPublisherHealthIndicator health = new AuditAnchorPublisherHealthIndicator();
        OpsMetrics metrics = mock(OpsMetrics.class);
        AuditAnchorWorker worker = new AuditAnchorWorker(outbox, publisher, health, metrics, 1, "worker-1");

        worker.publishPending();

        assertThat(outbox.pendingCount()).isEqualTo(1);
        verify(metrics).auditAnchor("failure");
        assertThat(health.health().getDetails()).containsEntry("consecutiveFailures", 1);
    }

    private AuditEvent event(long sequence) {
        return new AuditEvent(
                "trace-sensitive", AuditEventType.PLAN_GENERATED,
                Instant.parse("2026-07-14T10:00:00Z").plusSeconds(sequence), true, Map.of(), "",
                "p".repeat(64), "h".repeat(64), sequence, 2, "key-v1");
    }
}

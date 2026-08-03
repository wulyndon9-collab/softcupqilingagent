package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryAuditAnchorOutboxRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-07-14T10:00:00Z");

    @Test
    void coalescesLatestHeadAndDoesNotLoseAnUpdatePublishedDuringAClaim() {
        InMemoryAuditAnchorOutboxRepository repository = new InMemoryAuditAnchorOutboxRepository();
        repository.enqueue(event(1, "a"), NOW);

        AuditAnchorOutboxEntry first = repository.claimNext(
                "worker-1", NOW, NOW.plusSeconds(30)).orElseThrow();
        repository.enqueue(event(2, "b"), NOW.plusSeconds(1));
        repository.markPublished(first, "worker-1", NOW.plusSeconds(2));

        assertThat(repository.pendingCount()).isEqualTo(1);
        AuditAnchorOutboxEntry second = repository.claimNext(
                "worker-2", NOW.plusSeconds(2), NOW.plusSeconds(32)).orElseThrow();
        assertThat(second.sequence()).isEqualTo(2);
        assertThat(second.publishedSequence()).isEqualTo(1);

        repository.markPublished(second, "worker-2", NOW.plusSeconds(3));
        assertThat(repository.pendingCount()).isZero();
    }

    @Test
    void expiredClaimsCanBeRecoveredButOwnershipIsStillEnforced() {
        InMemoryAuditAnchorOutboxRepository repository = new InMemoryAuditAnchorOutboxRepository();
        repository.enqueue(event(1, "a"), NOW);
        AuditAnchorOutboxEntry first = repository.claimNext(
                "worker-1", NOW, NOW.plusSeconds(5)).orElseThrow();

        assertThat(repository.claimNext("worker-2", NOW.plusSeconds(4), NOW.plusSeconds(9))).isEmpty();
        AuditAnchorOutboxEntry recovered = repository.claimNext(
                "worker-2", NOW.plusSeconds(6), NOW.plusSeconds(11)).orElseThrow();
        assertThatThrownBy(() -> repository.markPublished(first, "worker-1", NOW.plusSeconds(7)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ownership");
        repository.release(recovered, "worker-2", "PUBLISH_FAILED", NOW.plusSeconds(10));
        assertThat(repository.claimNext("worker-3", NOW.plusSeconds(9), NOW.plusSeconds(15))).isEmpty();
        assertThat(repository.claimNext("worker-3", NOW.plusSeconds(10), NOW.plusSeconds(15))).isPresent();
    }

    private AuditEvent event(long sequence, String hashPrefix) {
        return new AuditEvent(
                "trace-sensitive", AuditEventType.PLAN_GENERATED, NOW.plusSeconds(sequence), true, Map.of(), "",
                "p".repeat(64), hashPrefix.repeat(64), sequence, 2, "key-v1");
    }
}

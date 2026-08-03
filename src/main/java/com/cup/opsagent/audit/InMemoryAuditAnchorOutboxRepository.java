package com.cup.opsagent.audit;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Repository
@Profile("!postgres")
public class InMemoryAuditAnchorOutboxRepository implements AuditAnchorOutboxRepository {

    private final Map<String, AuditAnchorOutboxEntry> entries = new HashMap<>();

    @Override
    public synchronized void enqueue(AuditEvent event, Instant now) {
        validateSigned(event, now);
        String key = event.traceId();
        AuditAnchorOutboxEntry current = entries.get(key);
        if (current != null && current.sequence() >= event.sequence()) {
            return;
        }
        Instant createdAt = current == null ? now : current.createdAt();
        long published = current == null ? 0 : current.publishedSequence();
        String claimedBy = current == null ? "" : current.claimedBy();
        Instant claimExpiresAt = current == null ? null : current.claimExpiresAt();
        int attempts = current == null ? 0 : current.attemptCount();
        entries.put(key, new AuditAnchorOutboxEntry(
                event.traceId(), event.sequence(), event.eventHash(), event.keyId(), event.eventTime(),
                published, claimedBy, claimExpiresAt, attempts, now, "", createdAt, now));
    }

    @Override
    public synchronized Optional<AuditAnchorOutboxEntry> claimNext(
            String workerId,
            Instant now,
            Instant lockExpiresAt
    ) {
        requireWorker(workerId, now, lockExpiresAt);
        Optional<AuditAnchorOutboxEntry> candidate = entries.values().stream()
                .filter(AuditAnchorOutboxEntry::pending)
                .filter(entry -> !entry.nextAttemptAt().isAfter(now))
                .filter(entry -> entry.claimedBy().isBlank()
                        || entry.claimExpiresAt() == null || !entry.claimExpiresAt().isAfter(now))
                .min(Comparator.comparing(AuditAnchorOutboxEntry::updatedAt)
                        .thenComparing(AuditAnchorOutboxEntry::traceId));
        return candidate.map(entry -> {
            AuditAnchorOutboxEntry claimed = state(entry, entry.publishedSequence(), workerId, lockExpiresAt,
                    entry.attemptCount(), entry.nextAttemptAt(), entry.lastErrorCode(), now);
            entries.put(entry.traceId(), claimed);
            return claimed;
        });
    }

    @Override
    public synchronized void markPublished(AuditAnchorOutboxEntry entry, String workerId, Instant publishedAt) {
        AuditAnchorOutboxEntry current = owned(entry, workerId);
        long publishedSequence = Math.max(current.publishedSequence(), entry.sequence());
        entries.put(current.traceId(), state(
                current, publishedSequence, "", null, 0, publishedAt, "", publishedAt));
    }

    @Override
    public synchronized void release(
            AuditAnchorOutboxEntry entry,
            String workerId,
            String errorCode,
            Instant retryAt
    ) {
        AuditAnchorOutboxEntry current = owned(entry, workerId);
        String safeError = errorCode == null ? "PUBLISH_FAILED" : errorCode.trim();
        if (!safeError.matches("[A-Z0-9_]{1,64}")) {
            safeError = "PUBLISH_FAILED";
        }
        entries.put(current.traceId(), state(
                current, current.publishedSequence(), "", null, current.attemptCount() + 1,
                retryAt, safeError, retryAt));
    }

    @Override
    public synchronized long pendingCount() {
        return entries.values().stream().filter(AuditAnchorOutboxEntry::pending).count();
    }

    private AuditAnchorOutboxEntry owned(AuditAnchorOutboxEntry expected, String workerId) {
        AuditAnchorOutboxEntry current = entries.get(expected.traceId());
        if (current == null || workerId == null || !workerId.equals(current.claimedBy())) {
            throw new IllegalStateException("audit anchor claim ownership changed");
        }
        return current;
    }

    private AuditAnchorOutboxEntry state(
            AuditAnchorOutboxEntry current,
            long publishedSequence,
            String claimedBy,
            Instant claimExpiresAt,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant updatedAt
    ) {
        return new AuditAnchorOutboxEntry(
                current.traceId(), current.sequence(), current.rootHash(), current.keyId(),
                current.eventTime(), publishedSequence, claimedBy, claimExpiresAt, attempts, nextAttemptAt,
                lastError, current.createdAt(), updatedAt);
    }

    private void validateSigned(AuditEvent event, Instant now) {
        if (event == null || now == null || event.sequence() <= 0
                || event.eventHash().isBlank() || event.keyId().isBlank()) {
            throw new IllegalArgumentException("only signed audit events can be anchored");
        }
    }

    private void requireWorker(String workerId, Instant now, Instant lockExpiresAt) {
        if (workerId == null || workerId.isBlank() || now == null || lockExpiresAt == null
                || !lockExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException("valid audit anchor worker and lock are required");
        }
    }

}

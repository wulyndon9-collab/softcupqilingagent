package com.cup.opsagent.audit;

import java.time.Instant;
import java.util.Optional;

public interface AuditAnchorOutboxRepository {

    AuditAnchorOutboxRepository NOOP = new AuditAnchorOutboxRepository() {
        @Override public void enqueue(AuditEvent event, Instant now) { }
        @Override public Optional<AuditAnchorOutboxEntry> claimNext(String workerId, Instant now, Instant lockExpiresAt) {
            return Optional.empty();
        }
        @Override public void markPublished(AuditAnchorOutboxEntry entry, String workerId, Instant publishedAt) { }
        @Override public void release(AuditAnchorOutboxEntry entry, String workerId, String errorCode, Instant retryAt) { }
        @Override public long pendingCount() { return 0; }
    };

    void enqueue(AuditEvent event, Instant now);

    Optional<AuditAnchorOutboxEntry> claimNext(String workerId, Instant now, Instant lockExpiresAt);

    void markPublished(AuditAnchorOutboxEntry entry, String workerId, Instant publishedAt);

    void release(AuditAnchorOutboxEntry entry, String workerId, String errorCode, Instant retryAt);

    long pendingCount();
}

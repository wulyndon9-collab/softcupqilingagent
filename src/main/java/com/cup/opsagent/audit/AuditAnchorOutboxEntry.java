package com.cup.opsagent.audit;

import java.time.Instant;

public record AuditAnchorOutboxEntry(
        String traceId,
        long sequence,
        String rootHash,
        String keyId,
        Instant eventTime,
        long publishedSequence,
        String claimedBy,
        Instant claimExpiresAt,
        int attemptCount,
        Instant nextAttemptAt,
        String lastErrorCode,
        Instant createdAt,
        Instant updatedAt
) {
    public AuditAnchorOutboxEntry {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("audit anchor outbox trace is required");
        }
        if (sequence <= 0 || publishedSequence < 0 || publishedSequence > sequence || attemptCount < 0) {
            throw new IllegalArgumentException("audit anchor outbox sequence state is invalid");
        }
        if (rootHash == null || rootHash.isBlank() || keyId == null || keyId.isBlank()
                || eventTime == null || nextAttemptAt == null || createdAt == null || updatedAt == null) {
            throw new IllegalArgumentException("audit anchor outbox evidence and timestamps are required");
        }
        claimedBy = claimedBy == null ? "" : claimedBy;
        lastErrorCode = lastErrorCode == null ? "" : lastErrorCode;
    }

    public AuditAnchor anchor() {
        return AuditAnchor.from(traceId, sequence, rootHash, keyId, eventTime);
    }

    public boolean pending() {
        return publishedSequence < sequence;
    }
}

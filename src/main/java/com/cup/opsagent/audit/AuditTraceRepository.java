package com.cup.opsagent.audit;

import java.util.Collection;
import java.util.Optional;

public interface AuditTraceRepository {

    void save(AuditTrace auditTrace);

    /**
     * Appends and signs one event against the latest persisted event while holding the repository's
     * per-trace serialization boundary. Implementations must never derive the next sequence from a
     * stale caller-side snapshot.
     */
    AuditEvent append(String traceId, AuditEvent event, AuditKeyProvider keyProvider);

    Optional<AuditTrace> findByTraceId(String traceId);

    Collection<AuditTrace> findAll(int offset, int limit);

    long count();

    default Collection<AuditTrace> findAll() {
        return findAll(0, 1_000);
    }
}

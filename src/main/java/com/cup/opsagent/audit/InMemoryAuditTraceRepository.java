package com.cup.opsagent.audit;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Repository
@Profile("!postgres")
public class InMemoryAuditTraceRepository implements AuditTraceRepository {

    private final Map<String, AuditTrace> traces = new ConcurrentHashMap<>();

    @Override
    public void save(AuditTrace auditTrace) {
        traces.put(auditTrace.getTraceId(), auditTrace);
    }

    @Override
    public AuditEvent append(String traceId, AuditEvent event, AuditKeyProvider keyProvider) {
        if (event == null || !traceId.equals(event.traceId())) {
            throw new IllegalArgumentException("audit event traceId does not match append target");
        }
        AuditTrace trace = findByTraceId(traceId)
                .orElseThrow(() -> new java.util.NoSuchElementException("audit trace not found: " + traceId));
        synchronized (trace) {
            trace.addEvent(event, keyProvider);
            return trace.getEvents().getLast();
        }
    }

    @Override
    public Optional<AuditTrace> findByTraceId(String traceId) {
        return Optional.ofNullable(traces.get(traceId));
    }

    @Override
    public Collection<AuditTrace> findAll(int offset, int limit) {
        return traces.values().stream()
                .sorted(java.util.Comparator.comparing(AuditTrace::getStartedAt).reversed()
                        .thenComparing(AuditTrace::getTraceId))
                .skip(offset)
                .limit(limit)
                .toList();
    }

    @Override
    public long count() {
        return traces.size();
    }
}

package com.cup.opsagent.audit;

import java.time.Instant;
import java.util.List;

/**
 * A read-only, deterministic diagnosis derived from already signed audit
 * events. It is deliberately not persisted or appended to the audit chain:
 * the original evidence remains immutable while the interpretation can evolve.
 */
public record TraceRetrospective(
        String traceId,
        String status,
        String failurePhase,
        String failureEventType,
        String failureReason,
        String conclusion,
        String recommendedAction,
        int totalEvents,
        int completedEvents,
        int retryCount,
        Instant failureAt,
        List<TraceRetrospectiveEvidence> evidence
) {
}

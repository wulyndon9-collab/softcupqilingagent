package com.cup.opsagent.audit;

import java.time.Instant;

/** Small, human-readable evidence pointer back into the signed trace. */
public record TraceRetrospectiveEvidence(
        long sequence,
        String eventType,
        boolean success,
        Instant eventTime,
        String reason
) {
}

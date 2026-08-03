package com.cup.opsagent.audit;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.LinkedHashMap;

public record AuditEvent(
        String traceId,
        AuditEventType eventType,
        Instant eventTime,
        boolean success,
        Map<String, Object> payload,
        String errorMessage,
        String previousHash,
        String eventHash,
        long sequence,
        int schemaVersion,
        String keyId
) {
    public AuditEvent {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId must not be blank");
        }
        if (eventType == null) {
            throw new IllegalArgumentException("eventType must not be null");
        }
        eventTime = eventTime == null ? Instant.now() : eventTime;
        payload = payload == null ? Map.of() : Map.copyOf(payload);
        errorMessage = errorMessage == null ? "" : errorMessage;
        previousHash = previousHash == null ? "" : previousHash;
        eventHash = eventHash == null ? "" : eventHash;
        keyId = keyId == null ? "" : keyId;
    }

    public AuditEvent(
            String traceId,
            AuditEventType eventType,
            Instant eventTime,
            boolean success,
            Map<String, Object> payload,
            String errorMessage,
            String previousHash,
            String eventHash
    ) {
        this(traceId, eventType, eventTime, success, payload, errorMessage, previousHash, eventHash,
                0, 1, "legacy-sha256");
    }

    public static AuditEvent success(String traceId, AuditEventType eventType, Map<String, Object> payload) {
        return new AuditEvent(traceId, eventType, Instant.now(), true, payload, null, "", "", 0, 2, "");
    }

    public static AuditEvent failure(String traceId, AuditEventType eventType, Map<String, Object> payload, String errorMessage) {
        return new AuditEvent(traceId, eventType, Instant.now(), false, payload, errorMessage, "", "", 0, 2, "");
    }

    public AuditEvent withHashes(String previousHash, String eventHash) {
        return new AuditEvent(traceId, eventType, eventTime, success, payload, errorMessage, previousHash, eventHash,
                sequence, schemaVersion, keyId);
    }

    public AuditEvent withEnvelope(long sequence, int schemaVersion, String keyId, String previousHash, String eventHash) {
        // The canonical hash deliberately uses millisecond precision. Normalize the value before
        // signing and persistence as well: some databases round sub-millisecond timestamps and can
        // otherwise carry 999.999µs into the next millisecond, invalidating a correctly signed event
        // when it is read back.
        Instant canonicalEventTime = eventTime.truncatedTo(ChronoUnit.MILLIS);
        return new AuditEvent(traceId, eventType, canonicalEventTime, success, payload, errorMessage, previousHash, eventHash,
                sequence, schemaVersion, keyId);
    }

    public AuditEvent withPayloadEntry(String key, Object value) {
        Map<String, Object> nextPayload = new LinkedHashMap<>(payload);
        nextPayload.put(key, value == null ? "" : value);
        return new AuditEvent(traceId, eventType, eventTime, success, Map.copyOf(nextPayload), errorMessage,
                previousHash, eventHash, sequence, schemaVersion, keyId);
    }
}

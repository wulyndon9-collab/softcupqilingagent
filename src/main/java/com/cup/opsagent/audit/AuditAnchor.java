package com.cup.opsagent.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Privacy-reduced chain-head evidence sent to an external immutable system.
 * Raw trace identifiers stay in PostgreSQL; only a deterministic reference leaves the service.
 */
public record AuditAnchor(
        String anchorId,
        String traceReference,
        long sequence,
        String rootHash,
        String keyId,
        int schemaVersion,
        Instant eventTime
) {
    public AuditAnchor {
        requireHex(anchorId, "anchorId");
        requireHex(traceReference, "traceReference");
        if (sequence <= 0 || schemaVersion <= 0) {
            throw new IllegalArgumentException("audit anchor sequence and schemaVersion must be positive");
        }
        requireText(rootHash, "rootHash");
        requireText(keyId, "keyId");
        if (eventTime == null) {
            throw new IllegalArgumentException("audit anchor eventTime must not be null");
        }
    }

    static AuditAnchor from(String traceId, long sequence, String rootHash, String keyId, Instant eventTime) {
        String traceReference = sha256("trace\n" + traceId);
        String anchorId = sha256("anchor-v1\n" + traceReference + "\n"
                + sequence + "\n" + rootHash + "\n" + keyId);
        return new AuditAnchor(anchorId, traceReference, sequence, rootHash, keyId, 1, eventTime);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void requireHex(String value, String field) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a SHA-256 hex digest");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}

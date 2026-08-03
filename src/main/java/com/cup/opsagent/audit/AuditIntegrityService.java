package com.cup.opsagent.audit;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import com.cup.opsagent.observability.OpsMetrics;

import java.util.List;

@Service
public class AuditIntegrityService {

    private final AuditLogService auditLogService;
    private final AuditKeyProvider keyProvider;
    private final OpsMetrics metrics;

    @Autowired
    public AuditIntegrityService(
            AuditLogService auditLogService,
            AuditKeyProvider keyProvider,
            OpsMetrics metrics
    ) {
        this.auditLogService = auditLogService;
        this.keyProvider = keyProvider;
        this.metrics = metrics == null ? OpsMetrics.NOOP : metrics;
    }

    public AuditIntegrityService(AuditLogService auditLogService, AuditKeyProvider keyProvider) {
        this(auditLogService, keyProvider, OpsMetrics.NOOP);
    }

    public AuditIntegrityService(AuditLogService auditLogService) {
        this(auditLogService, LocalAuditKeyProvider.development(), OpsMetrics.NOOP);
    }

    public AuditIntegrityResult check(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId must not be blank");
        }
        AuditIntegrityResult result = auditLogService.findTrace(traceId)
                .map(this::checkTrace)
                .orElseGet(() -> AuditIntegrityResult.missing(traceId));
        metrics.auditIntegrity(!result.found() ? "missing" : result.valid() ? "valid" : "invalid");
        return result;
    }

    private AuditIntegrityResult checkTrace(AuditTrace trace) {
        List<AuditEvent> events = trace.getEvents();
        String previousHash = AuditHasher.GENESIS_HASH;
        for (int index = 0; index < events.size(); index++) {
            AuditEvent event = events.get(index);
            String lastEventHash = lastEventHash(events);
            if (!previousHash.equals(event.previousHash())) {
                return AuditIntegrityResult.invalid(
                        trace.getTraceId(),
                        events.size(),
                        lastEventHash,
                        "event[" + index + "] previousHash mismatch"
                );
            }
            if (event.sequence() != index + 1L) {
                return AuditIntegrityResult.invalid(
                        trace.getTraceId(), events.size(), lastEventHash,
                        "event[" + index + "] sequence mismatch");
            }
            String expectedHash;
            if (event.schemaVersion() == 1 && "legacy-sha256".equals(event.keyId())) {
                expectedHash = AuditHasher.legacyHashEvent(event, previousHash);
            } else {
                AuditSigningKey key = keyProvider.findKey(event.keyId()).orElse(null);
                if (key == null) {
                    return AuditIntegrityResult.invalid(
                            trace.getTraceId(), events.size(), lastEventHash,
                            "event[" + index + "] signing key is unavailable");
                }
                expectedHash = AuditHasher.hashEvent(event, previousHash, key);
            }
            if (!expectedHash.equals(event.eventHash())) {
                return AuditIntegrityResult.invalid(
                        trace.getTraceId(),
                        events.size(),
                        lastEventHash,
                        "event[" + index + "] eventHash mismatch"
                );
            }
            previousHash = event.eventHash();
        }
        return AuditIntegrityResult.valid(trace.getTraceId(), events.size(), lastEventHash(events));
    }

    private String lastEventHash(List<AuditEvent> events) {
        return events == null || events.isEmpty() ? "" : events.getLast().eventHash();
    }
}

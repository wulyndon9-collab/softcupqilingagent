package com.cup.opsagent.audit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.cup.opsagent.planner.llm.provider.LlmSafeLogSanitizer;
import org.slf4j.MDC;

@Service
public class AuditLogService {

    private final AuditTraceRepository auditTraceRepository;
    private final AuditKeyProvider keyProvider;
    private final AuditAnchorOutboxRepository anchorOutbox;

    @Autowired
    public AuditLogService(
            AuditTraceRepository auditTraceRepository,
            AuditKeyProvider keyProvider,
            AuditAnchorOutboxRepository anchorOutbox
    ) {
        this.auditTraceRepository = auditTraceRepository;
        this.keyProvider = keyProvider;
        this.anchorOutbox = anchorOutbox;
    }

    public AuditLogService(AuditTraceRepository auditTraceRepository, AuditKeyProvider keyProvider) {
        this(auditTraceRepository, keyProvider, AuditAnchorOutboxRepository.NOOP);
    }

    public AuditLogService(AuditTraceRepository auditTraceRepository) {
        this(auditTraceRepository, LocalAuditKeyProvider.development(), AuditAnchorOutboxRepository.NOOP);
    }

    public AuditLogService() {
        this(new InMemoryAuditTraceRepository(), LocalAuditKeyProvider.development(), AuditAnchorOutboxRepository.NOOP);
    }

    @Transactional
    public AuditTrace startTrace(String userInput) {
        String traceId = UUID.randomUUID().toString();
        String safeUserInput = LlmSafeLogSanitizer.sanitizeForAudit(userInput);
        AuditTrace trace = new AuditTrace(traceId, safeUserInput);
        auditTraceRepository.save(trace);
        append(traceId, AuditEvent.success(traceId, AuditEventType.RECEIVE_REQUEST, Map.of("userInput", safeUserInput)));
        return trace;
    }

    public AuditTrace ensureTrace(String traceId, String userInput) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId must not be blank");
        }
        Optional<AuditTrace> existing = auditTraceRepository.findByTraceId(traceId);
        if (existing.isPresent()) {
            return existing.get();
        }
        AuditTrace trace = new AuditTrace(
                traceId, LlmSafeLogSanitizer.sanitizeForAudit(userInput));
        auditTraceRepository.save(trace);
        return trace;
    }

    @Transactional
    public void append(String traceId, AuditEvent event) {
        String requestId = MDC.get("requestId");
        AuditEvent signed = auditTraceRepository.append(traceId,
                requestId == null || requestId.isBlank() ? event : event.withPayloadEntry("requestId", requestId),
                keyProvider);
        anchorOutbox.enqueue(signed, java.time.Instant.now());
    }

    @Transactional
    public void finish(String traceId, String status, String finalAnswer) {
        auditTraceRepository.findByTraceId(traceId).ifPresent(trace -> {
            trace.finish(status, finalAnswer);
            auditTraceRepository.save(trace);
            append(traceId, AuditEvent.success(traceId, AuditEventType.FINAL_RESPONSE, Map.of(
                    "status", status,
                    "finalAnswer", finalAnswer
            )));
        });
    }

    public void conclude(String traceId, String status, String finalAnswer) {
        auditTraceRepository.findByTraceId(traceId).ifPresent(trace -> {
            trace.finish(status, finalAnswer);
            auditTraceRepository.save(trace);
        });
    }

    public Optional<AuditTrace> findTrace(String traceId) {
        return auditTraceRepository.findByTraceId(traceId);
    }

    public Collection<AuditTrace> listTraces() {
        return auditTraceRepository.findAll().stream()
                .sorted(Comparator.comparing(AuditTrace::getStartedAt).reversed())
                .toList();
    }

    public Collection<AuditTrace> listTraces(int offset, int limit) {
        return auditTraceRepository.findAll(offset, limit);
    }

    public long countTraces() {
        return auditTraceRepository.count();
    }
}

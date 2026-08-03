package com.cup.opsagent.audit;

import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Converts an immutable event chain into a deterministic incident traceback.
 * No model is invoked and no audit event is modified or added by this service.
 */
@Service
public class TraceRetrospectiveService {

    private static final int MAX_EVIDENCE = 8;

    public TraceRetrospective analyze(AuditTrace trace) {
        if (trace == null) {
            throw new IllegalArgumentException("trace must not be null");
        }
        List<AuditEvent> events = trace.getEvents();
        List<AuditEvent> failures = events.stream().filter(this::isFailure).toList();
        AuditEvent failure = failures.isEmpty() ? null : failures.getLast();
        String phase = failure == null ? "NONE" : phaseFor(failure.eventType());
        String reason = failure == null ? "" : readableReason(failure);
        int retryCount = (int) events.stream()
                .filter(event -> event.eventType() == AuditEventType.LLM_PROVIDER_RETRY_SCHEDULED)
                .count();
        String status = failure == null ? "NO_FAILURE_DETECTED" : "FAILURE_LOCATED";
        return new TraceRetrospective(
                trace.getTraceId(), status, phase,
                failure == null ? "" : failure.eventType().name(),
                reason,
                failure == null
                        ? "No failed audit event was found in this trace; the recorded execution path completed without a traceable exception."
                        : "Failure was located automatically at the " + phase.toLowerCase(Locale.ROOT).replace('_', ' ')
                                + " phase. Earlier successful evidence remains available below.",
                failure == null ? "No remediation is required from this trace." : recommendedAction(phase, retryCount),
                events.size(), (int) events.stream().filter(event -> !isFailure(event)).count(), retryCount,
                failure == null ? null : failure.eventTime(), evidence(events, failure));
    }

    private List<TraceRetrospectiveEvidence> evidence(List<AuditEvent> events, AuditEvent failure) {
        return events.stream()
                .filter(event -> isFailure(event) || event.eventType() == AuditEventType.LLM_PROVIDER_RETRY_SCHEDULED
                        || event.eventType() == AuditEventType.TOOL_EXECUTED
                        || event.eventType() == AuditEventType.VERIFICATION_PASSED)
                .sorted(Comparator.comparingLong(AuditEvent::sequence))
                .limit(MAX_EVIDENCE)
                .map(event -> new TraceRetrospectiveEvidence(event.sequence(), event.eventType().name(), !isFailure(event),
                        event.eventTime(), event == failure ? readableReason(event) : compactEvidence(event)))
                .toList();
    }

    private String compactEvidence(AuditEvent event) {
        Object toolName = event.payload().get("toolName");
        Object status = event.payload().get("status");
        if (toolName != null && !String.valueOf(toolName).isBlank()) {
            return "tool=" + String.valueOf(toolName);
        }
        if (status != null && !String.valueOf(status).isBlank()) {
            return "status=" + String.valueOf(status);
        }
        return event.success() ? "recorded as successful" : readableReason(event);
    }

    private String readableReason(AuditEvent event) {
        if (event.errorMessage() != null && !event.errorMessage().isBlank()) {
            return event.errorMessage();
        }
        Object error = event.payload().get("errorMessage");
        if (error != null && !String.valueOf(error).isBlank()) {
            return String.valueOf(error);
        }
        Object code = event.payload().get("providerErrorCode");
        if (code != null && !String.valueOf(code).isBlank()) {
            return String.valueOf(code);
        }
        Object reason = event.payload().get("reason");
        if (reason != null && !String.valueOf(reason).isBlank()) {
            return String.valueOf(reason);
        }
        Object failureCode = event.payload().get("failureCode");
        if (failureCode != null && !String.valueOf(failureCode).isBlank()
                && !"none".equalsIgnoreCase(String.valueOf(failureCode))) {
            return String.valueOf(failureCode);
        }
        Object status = event.payload().get("status");
        if (status != null && !String.valueOf(status).isBlank()) {
            return "status=" + status;
        }
        return "The audit event reports failure without an additional reason.";
    }

    /**
     * Older persisted traces may have used a successful envelope for a typed
     * failure event. Treat the event type as authoritative so retrospective
     * analysis remains correct across upgrades.
     */
    private boolean isFailure(AuditEvent event) {
        if (!event.success()) {
            return true;
        }
        return switch (event.eventType()) {
            case EXECUTION_FAILED, VERIFICATION_FAILED, RECOVERY_FAILED,
                    LLM_PLANNING_FAILED, LLM_PROVIDER_RETRY_EXHAUSTED,
                    EXECUTION_UNCERTAIN, EXECUTION_RECOVERY_REQUIRED -> true;
            default -> false;
        };
    }

    private String phaseFor(AuditEventType type) {
        String name = type.name();
        if (name.startsWith("LLM_")) return "MODEL_PROVIDER";
        if (name.startsWith("RAG_")) return "KNOWLEDGE_RETRIEVAL";
        if (name.startsWith("CONTEXT_")) return "CONTEXT_COLLECTION";
        if (name.contains("PLAN") || name.contains("PLANNING")) return "PLANNING";
        if (name.contains("INTENT") || name.contains("POLICY") || name.contains("VALIDATION")) return "SAFETY_GATE";
        if (name.contains("APPROVAL") || name.contains("LEASE")) return "APPROVAL";
        if (name.contains("VERIFICATION")) return "VERIFICATION";
        if (name.contains("RECOVERY")) return "RECOVERY";
        if (name.contains("MCP_")) return "MCP_ADAPTER";
        if (name.contains("EXECUTION") || name.contains("TOOL_EXECUTED")) return "EXECUTION";
        return "ORCHESTRATION";
    }

    private String recommendedAction(String phase, int retryCount) {
        return switch (phase) {
            case "MODEL_PROVIDER" -> retryCount > 0
                    ? "Provider retries were exhausted. Check the provider status, timeout budget and request compatibility before retrying."
                    : "Check provider connectivity and request compatibility; no tool execution occurred after this planning failure.";
            case "KNOWLEDGE_RETRIEVAL" -> "Check the knowledge provider and source availability, then rerun the read-only retrieval step.";
            case "SAFETY_GATE" -> "Review the denied intent, policy or argument evidence. Change the request or obtain an approval; do not bypass the gate.";
            case "APPROVAL" -> "Review the approval state, separation-of-duties requirement and lease expiry before taking another action.";
            case "EXECUTION" -> "Inspect the recorded tool result and verification evidence; use the governed recovery path if recovery is required.";
            case "VERIFICATION" -> "Treat the operation as unverified. Preserve evidence and run the defined verification or recovery procedure.";
            case "RECOVERY" -> "Escalate using the recorded recovery evidence; automated recovery itself did not complete.";
            default -> "Review the linked evidence events and rerun only the failed governed phase.";
        };
    }
}

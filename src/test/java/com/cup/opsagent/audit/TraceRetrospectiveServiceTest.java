package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TraceRetrospectiveServiceTest {

    private final TraceRetrospectiveService service = new TraceRetrospectiveService();

    @Test
    void locatesProviderFailureAndPreservesRetryEvidenceWithoutWritingToTrace() {
        AuditTrace trace = new AuditTrace("trace-provider", "diagnose a failed service");
        trace.addEvent(AuditEvent.success(trace.getTraceId(), AuditEventType.LLM_PLANNING_STARTED, Map.of()));
        trace.addEvent(AuditEvent.failure(trace.getTraceId(), AuditEventType.LLM_PROVIDER_RETRY_SCHEDULED,
                Map.of("providerErrorCode", "LLM_PROVIDER_TIMEOUT"), "provider timed out"));
        trace.addEvent(AuditEvent.failure(trace.getTraceId(), AuditEventType.LLM_PROVIDER_RETRY_EXHAUSTED,
                Map.of("providerErrorCode", "LLM_PROVIDER_TIMEOUT"), "provider timed out"));
        int originalEventCount = trace.getEvents().size();

        TraceRetrospective result = service.analyze(trace);

        assertThat(result.status()).isEqualTo("FAILURE_LOCATED");
        assertThat(result.failurePhase()).isEqualTo("MODEL_PROVIDER");
        assertThat(result.failureEventType()).isEqualTo("LLM_PROVIDER_RETRY_EXHAUSTED");
        assertThat(result.failureReason()).contains("timed out");
        assertThat(result.retryCount()).isEqualTo(1);
        assertThat(result.evidence()).hasSize(2);
        assertThat(trace.getEvents()).hasSize(originalEventCount);
    }

    @Test
    void reportsNoFailureWhenTheTraceContainsOnlySuccessfulEvents() {
        AuditTrace trace = new AuditTrace("trace-success", "read health");
        trace.addEvent(AuditEvent.success(trace.getTraceId(), AuditEventType.TOOL_EXECUTED, Map.of("toolName", "inspect_services")));

        TraceRetrospective result = service.analyze(trace);

        assertThat(result.status()).isEqualTo("NO_FAILURE_DETECTED");
        assertThat(result.failurePhase()).isEqualTo("NONE");
        assertThat(result.recommendedAction()).contains("No remediation");
    }

    @Test
    void recognizesTypedFailureFromLegacySuccessfulEnvelope() {
        AuditTrace trace = new AuditTrace("trace-legacy", "restart postgresql");
        trace.addEvent(AuditEvent.success(trace.getTraceId(), AuditEventType.TOOL_EXECUTED,
                Map.of("toolName", "restart_service", "success", false)));
        trace.addEvent(AuditEvent.success(trace.getTraceId(), AuditEventType.VERIFICATION_FAILED,
                Map.of("toolName", "restart_service", "reason", "restart execution did not succeed")));

        TraceRetrospective result = service.analyze(trace);

        assertThat(result.status()).isEqualTo("FAILURE_LOCATED");
        assertThat(result.failurePhase()).isEqualTo("VERIFICATION");
        assertThat(result.failureEventType()).isEqualTo("VERIFICATION_FAILED");
        assertThat(result.failureReason()).contains("restart execution did not succeed");
        assertThat(result.completedEvents()).isEqualTo(1);
        assertThat(result.evidence()).last().extracting(TraceRetrospectiveEvidence::success).isEqualTo(false);
    }
}

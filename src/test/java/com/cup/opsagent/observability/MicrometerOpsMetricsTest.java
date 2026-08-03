package com.cup.opsagent.observability;

import com.cup.opsagent.execution.ExecutionStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerOpsMetricsTest {

    @Test
    void recordsLowCardinalitySecurityWorkflowAndLatencyMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerOpsMetrics metrics = new MicrometerOpsMetrics(registry);

        metrics.authentication("unauthenticated");
        metrics.approvalRequested();
        metrics.approvalDecision("approve", "success");
        metrics.leaseConsumption("conflict");
        metrics.executionRequested(false);
        metrics.executionRequested(true);
        metrics.executionClaimed();
        metrics.executionCompleted(ExecutionStatus.SUCCEEDED, Duration.ofMillis(25));
        metrics.workerCycle("recovery_scan", "success", 3);
        metrics.auditIntegrity("invalid");
        metrics.auditAnchor("failure");
        metrics.ragRetrieval("failure", Duration.ofMillis(12));

        assertThat(counter(registry, "safeops.authentication.events", "outcome", "unauthenticated")).isEqualTo(1);
        assertThat(counter(registry, "safeops.approval.requests")).isEqualTo(1);
        assertThat(counter(registry, "safeops.approval.decisions", "decision", "approve", "outcome", "success"))
                .isEqualTo(1);
        assertThat(counter(registry, "safeops.execution.requests", "outcome", "new")).isEqualTo(1);
        assertThat(counter(registry, "safeops.execution.requests", "outcome", "duplicate")).isEqualTo(1);
        assertThat(counter(registry, "safeops.execution.worker.recovered", "cycle", "recovery_scan")).isEqualTo(3);
        assertThat(counter(registry, "safeops.audit.anchor.publications", "outcome", "failure")).isEqualTo(1);
        assertThat(registry.get("safeops.execution.duration").tag("status", "SUCCEEDED").timer().count()).isEqualTo(1);
        assertThat(registry.get("safeops.rag.retrieval.duration").tag("outcome", "failure").timer().totalTime(
                java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(12);
    }

    @Test
    void collapsesUnexpectedTagsInsteadOfCreatingUnboundedSeries() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerOpsMetrics metrics = new MicrometerOpsMetrics(registry);

        metrics.approvalDecision("actor-controlled-value", "unexpected-outcome-value");

        assertThat(counter(registry, "safeops.approval.decisions",
                "decision", "failure", "outcome", "failure")).isEqualTo(1);
        assertThat(registry.getMeters()).hasSize(1);
    }

    private double counter(SimpleMeterRegistry registry, String name, String... tags) {
        return registry.get(name).tags(tags).counter().count();
    }
}

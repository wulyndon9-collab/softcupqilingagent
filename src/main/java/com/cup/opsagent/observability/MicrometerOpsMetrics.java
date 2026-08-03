package com.cup.opsagent.observability;

import com.cup.opsagent.execution.ExecutionStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Component
public final class MicrometerOpsMetrics implements OpsMetrics {

    private static final Set<String> AUTH_OUTCOMES = Set.of("unauthenticated", "access_denied");
    private static final Set<String> DECISIONS = Set.of("approve", "reject");
    private static final Set<String> GENERIC_OUTCOMES = Set.of(
            "success", "failure", "conflict", "duplicate", "new", "valid", "invalid", "missing");
    private static final Set<String> WORKER_CYCLES = Set.of("poll", "recovery_scan");

    private final MeterRegistry registry;

    public MicrometerOpsMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void authentication(String outcome) {
        counter("safeops.authentication.events", "outcome", allowed(outcome, AUTH_OUTCOMES)).increment();
    }

    @Override
    public void approvalRequested() {
        counter("safeops.approval.requests").increment();
    }

    @Override
    public void approvalDecision(String decision, String outcome) {
        counter("safeops.approval.decisions",
                "decision", allowed(decision, DECISIONS),
                "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
    }

    @Override
    public void leaseConsumption(String outcome) {
        counter("safeops.lease.consumptions", "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
    }

    @Override
    public void executionRequested(boolean duplicate) {
        counter("safeops.execution.requests", "outcome", duplicate ? "duplicate" : "new").increment();
    }

    @Override
    public void executionClaimed() {
        counter("safeops.execution.claims").increment();
    }

    @Override
    public void executionCompleted(ExecutionStatus status, Duration duration) {
        String safeStatus = status == null ? "UNKNOWN" : status.name();
        Timer.builder("safeops.execution.duration")
                .description("Execution time from worker start to a persisted terminal or recovery state")
                .tag("status", safeStatus)
                .register(registry)
                .record(nonNegative(duration).toNanos(), TimeUnit.NANOSECONDS);
        counter("safeops.execution.completions", "status", safeStatus).increment();
    }

    @Override
    public void executionRecovery(String outcome) {
        counter("safeops.execution.recovery.events", "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
    }

    @Override
    public void workerCycle(String cycle, String outcome, int recovered) {
        counter("safeops.execution.worker.cycles",
                "cycle", allowed(cycle, WORKER_CYCLES),
                "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
        if (recovered > 0) {
            counter("safeops.execution.worker.recovered", "cycle", allowed(cycle, WORKER_CYCLES))
                    .increment(recovered);
        }
    }

    @Override
    public void auditIntegrity(String outcome) {
        counter("safeops.audit.integrity.checks", "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
    }

    @Override
    public void auditAnchor(String outcome) {
        counter("safeops.audit.anchor.publications", "outcome", allowed(outcome, GENERIC_OUTCOMES)).increment();
    }

    @Override
    public void ragRetrieval(String outcome, Duration duration) {
        String safeOutcome = allowed(outcome, GENERIC_OUTCOMES);
        Timer.builder("safeops.rag.retrieval.duration")
                .description("RAG augmentation latency")
                .tag("outcome", safeOutcome)
                .register(registry)
                .record(nonNegative(duration).toNanos(), TimeUnit.NANOSECONDS);
        counter("safeops.rag.retrievals", "outcome", safeOutcome).increment();
    }

    private Counter counter(String name, String... tags) {
        return Counter.builder(name).tags(tags).register(registry);
    }

    private String allowed(String value, Set<String> allowed) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return allowed.contains(normalized) ? normalized : "failure";
    }

    private Duration nonNegative(Duration duration) {
        return duration == null || duration.isNegative() ? Duration.ZERO : duration;
    }
}

package com.cup.opsagent.observability;

import com.cup.opsagent.execution.ExecutionRecord;
import com.cup.opsagent.execution.ExecutionStatus;
import com.cup.opsagent.execution.InMemoryExecutionRepository;
import com.cup.opsagent.tool.core.ToolIdempotency;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionMetricsBinderTest {

    @Test
    void exposesOneBoundedGaugePerExecutionStatus() {
        InMemoryExecutionRepository repository = new InMemoryExecutionRepository();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new ExecutionMetricsBinder(repository).bindTo(registry);

        Instant now = Instant.parse("2026-07-14T00:00:00Z");
        repository.createOrGet(new ExecutionRecord(
                "execution-1", "key-1", "lease-1", "approval-1", "trace-1", "a".repeat(64),
                "restart_service", Map.of(), ToolIdempotency.SAFE_RETRY, ExecutionStatus.PENDING,
                "", null, null, now, now, null, null, null, null, "", "", ""));

        assertThat(registry.get("safeops.execution.records").tag("status", "PENDING").gauge().value())
                .isEqualTo(1);
        assertThat(registry.get("safeops.execution.records").tag("status", "RUNNING").gauge().value())
                .isZero();
        assertThat(registry.find("safeops.execution.records").gauges()).hasSize(ExecutionStatus.values().length);
    }
}

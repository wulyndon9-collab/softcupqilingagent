package com.cup.opsagent.observability;

import com.cup.opsagent.execution.ExecutionRepository;
import com.cup.opsagent.execution.ExecutionStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

@Component
public final class ExecutionMetricsBinder implements MeterBinder {

    private final ExecutionRepository repository;

    public ExecutionMetricsBinder(ExecutionRepository repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (ExecutionStatus status : ExecutionStatus.values()) {
            Gauge.builder("safeops.execution.records", repository,
                            ignored -> repository.countByStatus(status))
                    .description("Persisted execution records by status")
                    .tag("status", status.name())
                    .register(registry);
        }
    }
}

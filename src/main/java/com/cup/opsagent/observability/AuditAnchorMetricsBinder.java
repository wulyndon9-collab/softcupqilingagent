package com.cup.opsagent.observability;

import com.cup.opsagent.audit.AuditAnchorOutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

@Component
public final class AuditAnchorMetricsBinder implements MeterBinder {

    private final AuditAnchorOutboxRepository outbox;

    public AuditAnchorMetricsBinder(AuditAnchorOutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("safeops.audit.anchor.pending", outbox, AuditAnchorOutboxRepository::pendingCount)
                .description("Audit traces whose latest chain head has not been externally published")
                .register(registry);
    }
}

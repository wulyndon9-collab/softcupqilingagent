package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuditSensitiveDataTest {

    @Test
    void startTraceRedactsSecretsBeforePersistenceAndHashing() {
        AuditLogService auditLog = new AuditLogService();

        AuditTrace trace = auditLog.startTrace("check status password=super-secret-value");
        AuditTrace persisted = auditLog.findTrace(trace.getTraceId()).orElseThrow();

        assertThat(persisted.getUserInput()).contains("password=[REDACTED]").doesNotContain("super-secret-value");
        assertThat(persisted.getEvents().getFirst().payload().toString()).doesNotContain("super-secret-value");
    }
}

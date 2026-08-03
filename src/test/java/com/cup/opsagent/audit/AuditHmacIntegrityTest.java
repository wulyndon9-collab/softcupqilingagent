package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuditHmacIntegrityTest {

    @Test
    void signsSequenceSchemaAndKeyIdentityIntoEveryEvent() {
        LocalAuditKeyProvider provider = new LocalAuditKeyProvider(
                "test-key-v1", "test-only-audit-signing-key-0000000001");
        AuditTrace trace = new AuditTrace("trace-1", "check load");

        trace.addEvent(AuditEvent.success("trace-1", AuditEventType.RECEIVE_REQUEST, Map.of("actorId", "actor-1")), provider);
        trace.addEvent(AuditEvent.success("trace-1", AuditEventType.PLAN_GENERATED, Map.of("steps", 1)), provider);

        assertThat(trace.getEvents()).extracting(AuditEvent::sequence).containsExactly(1L, 2L);
        assertThat(trace.getEvents()).extracting(AuditEvent::schemaVersion).containsOnly(2);
        assertThat(trace.getEvents()).extracting(AuditEvent::keyId).containsOnly("test-key-v1");
    }

    @Test
    void verificationFailsWhenSameKeyIdResolvesToDifferentSecret() {
        LocalAuditKeyProvider signingProvider = new LocalAuditKeyProvider(
                "test-key-v1", "test-only-audit-signing-key-0000000001");
        LocalAuditKeyProvider wrongProvider = new LocalAuditKeyProvider(
                "test-key-v1", "different-test-audit-key-00000000000002");
        InMemoryAuditTraceRepository repository = new InMemoryAuditTraceRepository();
        AuditLogService auditLog = new AuditLogService(repository, signingProvider);
        AuditTrace trace = auditLog.startTrace("check load");

        AuditIntegrityResult result = new AuditIntegrityService(auditLog, wrongProvider).check(trace.getTraceId());

        assertThat(result.valid()).isFalse();
        assertThat(result.failureReason()).contains("eventHash mismatch");
    }

    @Test
    void verificationFailsWhenSigningKeyHasBeenRemoved() {
        LocalAuditKeyProvider signingProvider = new LocalAuditKeyProvider(
                "retired-key", "test-only-audit-signing-key-0000000001");
        LocalAuditKeyProvider currentProvider = new LocalAuditKeyProvider(
                "current-key", "test-only-audit-signing-key-0000000002");
        InMemoryAuditTraceRepository repository = new InMemoryAuditTraceRepository();
        AuditLogService auditLog = new AuditLogService(repository, signingProvider);
        AuditTrace trace = auditLog.startTrace("check load");

        AuditIntegrityResult result = new AuditIntegrityService(auditLog, currentProvider).check(trace.getTraceId());

        assertThat(result.valid()).isFalse();
        assertThat(result.failureReason()).contains("signing key is unavailable");
    }
}

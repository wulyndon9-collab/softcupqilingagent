package com.cup.opsagent.audit;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("postgres")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:jdbc-audit-trace-repository-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
class JdbcAuditTraceRepositoryTest extends AuditTraceRepositoryContractTest {

    @Autowired
    private AuditTraceRepository auditTraceRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from audit_events");
        jdbcTemplate.update("delete from audit_traces");
    }

    @Override
    protected AuditTraceRepository repository() {
        return auditTraceRepository;
    }

    @org.junit.jupiter.api.Test
    void signedTimestampCannotRoundAcrossMillisecondBoundaryOnDatabaseRoundTrip() {
        String traceId = "trace-timestamp-boundary";
        auditTraceRepository.save(new AuditTrace(traceId, "timestamp precision"));
        LocalAuditKeyProvider keyProvider = new LocalAuditKeyProvider(
                "test-key", "test-only-audit-signing-key-0000000001");
        Instant boundary = Instant.parse("2026-07-18T12:34:56.999999900Z");
        AuditEvent unsigned = new AuditEvent(
                traceId,
                AuditEventType.PLAN_GENERATED,
                boundary,
                true,
                Map.of("boundary", true),
                "",
                "",
                "",
                0,
                2,
                ""
        );

        AuditEvent signed = auditTraceRepository.append(traceId, unsigned, keyProvider);
        AuditEvent persisted = auditTraceRepository.findByTraceId(traceId)
                .orElseThrow()
                .getEvents()
                .getFirst();

        assertThat(signed.eventTime()).isEqualTo(boundary.truncatedTo(ChronoUnit.MILLIS));
        assertThat(persisted.eventTime()).isEqualTo(signed.eventTime());
        assertThat(new AuditIntegrityService(
                new AuditLogService(auditTraceRepository, keyProvider), keyProvider)
                .check(traceId).valid()).isTrue();
    }
}

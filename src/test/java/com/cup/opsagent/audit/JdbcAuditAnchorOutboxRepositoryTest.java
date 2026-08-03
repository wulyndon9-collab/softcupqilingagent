package com.cup.opsagent.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@ActiveProfiles("postgres")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:jdbc-audit-anchor-outbox-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "ops-agent.execution.worker.enabled=false",
        "ops-agent.audit.anchor.worker.enabled=false"
})
class JdbcAuditAnchorOutboxRepositoryTest {

    @Autowired
    private AuditLogService auditLogService;

    @SpyBean
    private AuditAnchorOutboxRepository outbox;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from audit_anchor_outbox");
        jdbcTemplate.update("delete from audit_events");
        jdbcTemplate.update("delete from audit_traces");
    }

    @Test
    void auditAppendRegistersLatestHeadAndPublicationDoesNotLoseConcurrentNewHead() {
        AuditTrace trace = auditLogService.startTrace("anchor test");
        assertThat(outbox.pendingCount()).isEqualTo(1);
        AuditAnchorOutboxEntry first = outbox.claimNext(
                "worker-1", Instant.now(), Instant.now().plusSeconds(30)).orElseThrow();

        auditLogService.append(trace.getTraceId(), AuditEvent.success(
                trace.getTraceId(), AuditEventType.PLAN_GENERATED, Map.of("bounded", true)));
        outbox.markPublished(first, "worker-1", Instant.now());

        assertThat(outbox.pendingCount()).isEqualTo(1);
        AuditAnchorOutboxEntry latest = outbox.claimNext(
                "worker-2", Instant.now(), Instant.now().plusSeconds(30)).orElseThrow();
        assertThat(latest.sequence()).isEqualTo(first.sequence() + 1);
        assertThat(latest.publishedSequence()).isEqualTo(first.sequence());
        assertThat(latest.anchor().toString()).doesNotContain(trace.getTraceId());
    }

    @Test
    void outboxFailureRollsBackAuditEventInsteadOfCreatingAnUnanchorableGap() {
        auditLogService.ensureTrace("trace-rollback", "rollback test");
        doThrow(new IllegalStateException("injected outbox failure"))
                .when(outbox).enqueue(any(AuditEvent.class), any(Instant.class));

        assertThatThrownBy(() -> auditLogService.append("trace-rollback", AuditEvent.success(
                "trace-rollback", AuditEventType.PLAN_GENERATED, Map.of("bounded", true))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected outbox failure");

        Long events = jdbcTemplate.queryForObject(
                "select count(*) from audit_events where trace_id = ?", Long.class, "trace-rollback");
        assertThat(events).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from audit_anchor_outbox where trace_id = ?", Long.class, "trace-rollback")).isZero();
    }
}

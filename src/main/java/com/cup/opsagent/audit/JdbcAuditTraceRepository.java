package com.cup.opsagent.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
@Profile("postgres")
public class JdbcAuditTraceRepository implements AuditTraceRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcAuditTraceRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public void save(AuditTrace auditTrace) {
        int updated = jdbcTemplate.update("""
                            update audit_traces
                            set user_input = ?, started_at = ?, ended_at = ?, status = ?, final_answer = ?
                            where trace_id = ?
                            """,
                    auditTrace.getUserInput(),
                    timestamp(auditTrace.getStartedAt()),
                    timestamp(auditTrace.getEndedAt()),
                    auditTrace.getStatus(),
                    auditTrace.getFinalAnswer(),
                    auditTrace.getTraceId()
            );
        if (updated == 0) {
            jdbcTemplate.update("""
                            insert into audit_traces (trace_id, user_input, started_at, ended_at, status, final_answer)
                            values (?, ?, ?, ?, ?, ?)
                            """,
                    auditTrace.getTraceId(),
                    auditTrace.getUserInput(),
                    timestamp(auditTrace.getStartedAt()),
                    timestamp(auditTrace.getEndedAt()),
                    auditTrace.getStatus(),
                    auditTrace.getFinalAnswer()
            );
        }
        Long maximumSequence = jdbcTemplate.queryForObject(
                "select coalesce(max(sequence_no), 0) from audit_events where trace_id = ?",
                Long.class, auditTrace.getTraceId());
        long persistedSequence = maximumSequence == null ? 0 : maximumSequence;
        for (AuditEvent event : auditTrace.getEvents()) {
            if (event.sequence() <= persistedSequence) {
                continue;
            }
            jdbcTemplate.update("""
                            insert into audit_events (
                                trace_id, event_type, event_time, success, payload, error_message, previous_hash, event_hash,
                                sequence_no, schema_version, key_id
                            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    event.traceId(),
                    event.eventType().name(),
                    timestamp(event.eventTime()),
                    event.success(),
                    toJson(event.payload()),
                    event.errorMessage(),
                    event.previousHash(),
                    event.eventHash(),
                    event.sequence(),
                    event.schemaVersion(),
                    event.keyId()
            );
        }
    }

    @Override
    @Transactional
    public AuditEvent append(String traceId, AuditEvent event, AuditKeyProvider keyProvider) {
        if (event == null || !traceId.equals(event.traceId())) {
            throw new IllegalArgumentException("audit event traceId does not match append target");
        }
        // A real write is used as the serialization point. It takes a PostgreSQL/H2 row lock until
        // this transaction commits even on engines whose SELECT FOR UPDATE behaviour differs.
        int locked = jdbcTemplate.update("""
                update audit_traces
                set append_version = append_version + 1
                where trace_id = ?
                """, traceId);
        if (locked == 0) {
            throw new java.util.NoSuchElementException("audit trace not found: " + traceId);
        }
        List<AuditChainHead> heads = jdbcTemplate.query("""
                        select sequence_no, event_hash
                        from audit_events
                        where trace_id = ?
                        order by sequence_no desc
                        limit 1
                        """,
                (resultSet, rowNum) -> new AuditChainHead(
                        resultSet.getLong("sequence_no"), resultSet.getString("event_hash")), traceId);
        long sequence = heads.isEmpty() ? 1 : heads.getFirst().sequence() + 1;
        String previousHash = heads.isEmpty() ? AuditHasher.GENESIS_HASH : heads.getFirst().eventHash();
        AuditSigningKey key = keyProvider.currentKey();
        AuditEvent enveloped = event.withEnvelope(
                sequence, 2, key.keyId(), previousHash, "");
        AuditEvent signed = enveloped.withHashes(
                previousHash, AuditHasher.hashEvent(enveloped, previousHash, key));
        jdbcTemplate.update("""
                        insert into audit_events (
                            trace_id, event_type, event_time, success, payload, error_message, previous_hash, event_hash,
                            sequence_no, schema_version, key_id
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                signed.traceId(), signed.eventType().name(), timestamp(signed.eventTime()), signed.success(),
                toJson(signed.payload()), signed.errorMessage(), signed.previousHash(), signed.eventHash(),
                signed.sequence(), signed.schemaVersion(), signed.keyId());
        return signed;
    }

    @Override
    public Optional<AuditTrace> findByTraceId(String traceId) {
        return jdbcTemplate.query("""
                        select trace_id, user_input, started_at, ended_at, status, final_answer
                        from audit_traces
                        where trace_id = ?
                        """,
                (resultSet, rowNum) -> toTrace(
                        resultSet.getString("trace_id"), resultSet.getString("user_input"),
                        instant(resultSet.getTimestamp("started_at")), instant(resultSet.getTimestamp("ended_at")),
                        resultSet.getString("status"), resultSet.getString("final_answer")), traceId).stream().findFirst();
    }

    @Override
    public Collection<AuditTrace> findAll(int offset, int limit) {
        return jdbcTemplate.query("""
                        select trace_id, user_input, started_at, ended_at, status, final_answer
                        from audit_traces
                        order by started_at desc, trace_id asc
                        limit ? offset ?
                        """,
                (resultSet, rowNum) -> toTrace(
                        resultSet.getString("trace_id"),
                        resultSet.getString("user_input"),
                        instant(resultSet.getTimestamp("started_at")),
                        instant(resultSet.getTimestamp("ended_at")),
                        resultSet.getString("status"),
                        resultSet.getString("final_answer")
                ), limit, offset
        );
    }

    @Override
    public long count() {
        Long count = jdbcTemplate.queryForObject(
                "select count(*) from audit_traces", Long.class);
        return count == null ? 0 : count;
    }

    private AuditTrace toTrace(String traceId, String userInput, Instant startedAt, Instant endedAt, String status, String finalAnswer) {
        List<AuditEvent> events = jdbcTemplate.query("""
                        select trace_id, event_type, event_time, success, payload, error_message, previous_hash, event_hash,
                               sequence_no, schema_version, key_id
                        from audit_events
                        where trace_id = ?
                        order by sequence_no asc
                        """,
                (resultSet, rowNum) -> new AuditEvent(
                        resultSet.getString("trace_id"),
                        AuditEventType.valueOf(resultSet.getString("event_type")),
                        instant(resultSet.getTimestamp("event_time")),
                        resultSet.getBoolean("success"),
                        fromJson(resultSet.getString("payload")),
                        resultSet.getString("error_message"),
                        resultSet.getString("previous_hash"),
                        resultSet.getString("event_hash"),
                        resultSet.getLong("sequence_no"),
                        resultSet.getInt("schema_version"),
                        resultSet.getString("key_id")
                ),
                traceId
        );
        return new AuditTrace(traceId, userInput, startedAt, endedAt, status, finalAnswer, events);
    }

    private String toJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception exception) {
            throw new IllegalArgumentException("failed to serialize audit payload", exception);
        }
    }

    private Map<String, Object> fromJson(String value) {
        try {
            return objectMapper.readValue(value, MAP_TYPE);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to deserialize audit payload", exception);
        }
    }

    private Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private record AuditChainHead(long sequence, String eventHash) {
    }
}

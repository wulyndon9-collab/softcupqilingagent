package com.cup.opsagent.audit;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
@Profile("postgres")
public class JdbcAuditAnchorOutboxRepository implements AuditAnchorOutboxRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcAuditAnchorOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void enqueue(AuditEvent event, Instant now) {
        validateSigned(event, now);
        int updated = jdbcTemplate.update("""
                        update audit_anchor_outbox
                        set sequence_no = ?, root_hash = ?, key_id = ?, event_time = ?, next_attempt_at = ?,
                            last_error_code = '', updated_at = ?
                        where trace_id = ? and sequence_no < ?
                        """,
                event.sequence(), event.eventHash(), event.keyId(), timestamp(event.eventTime()), timestamp(now),
                timestamp(now), event.traceId(), event.sequence());
        if (updated == 0) {
            jdbcTemplate.update("""
                            insert into audit_anchor_outbox (
                                trace_id, sequence_no, root_hash, key_id, event_time,
                                published_sequence_no, claimed_by, claim_expires_at, attempt_count,
                                next_attempt_at, last_error_code, created_at, updated_at
                            ) values (?, ?, ?, ?, ?, 0, null, null, 0, ?, '', ?, ?)
                            """,
                    event.traceId(), event.sequence(), event.eventHash(), event.keyId(),
                    timestamp(event.eventTime()), timestamp(now), timestamp(now), timestamp(now));
        }
    }

    @Override
    @Transactional
    public Optional<AuditAnchorOutboxEntry> claimNext(String workerId, Instant now, Instant lockExpiresAt) {
        requireWorker(workerId, now, lockExpiresAt);
        record Candidate(String traceId) { }
        List<Candidate> candidates = jdbcTemplate.query("""
                        select trace_id
                        from audit_anchor_outbox
                        where published_sequence_no < sequence_no
                          and next_attempt_at <= ?
                          and (claimed_by is null or claim_expires_at <= ?)
                        order by updated_at, trace_id
                        limit 1 for update skip locked
                        """,
                (resultSet, rowNumber) -> new Candidate(resultSet.getString("trace_id")),
                timestamp(now), timestamp(now));
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        Candidate candidate = candidates.getFirst();
        int updated = jdbcTemplate.update("""
                        update audit_anchor_outbox
                        set claimed_by = ?, claim_expires_at = ?, updated_at = ?
                        where trace_id = ?
                          and published_sequence_no < sequence_no
                        """, workerId, timestamp(lockExpiresAt), timestamp(now),
                candidate.traceId());
        if (updated != 1) {
            return Optional.empty();
        }
        return find(candidate.traceId());
    }

    @Override
    public void markPublished(AuditAnchorOutboxEntry entry, String workerId, Instant publishedAt) {
        int updated = jdbcTemplate.update("""
                        update audit_anchor_outbox
                        set published_sequence_no = case
                                when published_sequence_no < ? then ? else published_sequence_no end,
                            claimed_by = null, claim_expires_at = null, attempt_count = 0,
                            next_attempt_at = ?, last_error_code = '', updated_at = ?
                        where trace_id = ? and claimed_by = ?
                        """,
                entry.sequence(), entry.sequence(), timestamp(publishedAt), timestamp(publishedAt),
                entry.traceId(), workerId);
        requireOne(updated);
    }

    @Override
    public void release(
            AuditAnchorOutboxEntry entry,
            String workerId,
            String errorCode,
            Instant retryAt
    ) {
        String safeError = errorCode != null && errorCode.matches("[A-Z0-9_]{1,64}")
                ? errorCode : "PUBLISH_FAILED";
        int updated = jdbcTemplate.update("""
                        update audit_anchor_outbox
                        set claimed_by = null, claim_expires_at = null, attempt_count = attempt_count + 1,
                            next_attempt_at = ?, last_error_code = ?, updated_at = ?
                        where trace_id = ? and claimed_by = ?
                        """,
                timestamp(retryAt), safeError, timestamp(retryAt),
                entry.traceId(), workerId);
        requireOne(updated);
    }

    @Override
    public long pendingCount() {
        Long count = jdbcTemplate.queryForObject(
                "select count(*) from audit_anchor_outbox where published_sequence_no < sequence_no", Long.class);
        return count == null ? 0 : count;
    }

    private Optional<AuditAnchorOutboxEntry> find(String traceId) {
        return jdbcTemplate.query("""
                        select trace_id, sequence_no, root_hash, key_id, event_time,
                               published_sequence_no, claimed_by, claim_expires_at, attempt_count,
                               next_attempt_at, last_error_code, created_at, updated_at
                        from audit_anchor_outbox
                        where trace_id = ?
                        """, rowMapper(), traceId).stream().findFirst();
    }

    private RowMapper<AuditAnchorOutboxEntry> rowMapper() {
        return (resultSet, rowNumber) -> new AuditAnchorOutboxEntry(
                resultSet.getString("trace_id"),
                resultSet.getLong("sequence_no"), resultSet.getString("root_hash"),
                resultSet.getString("key_id"), instant(resultSet.getTimestamp("event_time")),
                resultSet.getLong("published_sequence_no"), resultSet.getString("claimed_by"),
                instant(resultSet.getTimestamp("claim_expires_at")), resultSet.getInt("attempt_count"),
                instant(resultSet.getTimestamp("next_attempt_at")), resultSet.getString("last_error_code"),
                instant(resultSet.getTimestamp("created_at")), instant(resultSet.getTimestamp("updated_at")));
    }

    private void validateSigned(AuditEvent event, Instant now) {
        if (event == null || now == null || event.sequence() <= 0
                || event.eventHash().isBlank() || event.keyId().isBlank()) {
            throw new IllegalArgumentException("only signed audit events can be anchored");
        }
    }

    private void requireWorker(String workerId, Instant now, Instant lockExpiresAt) {
        if (workerId == null || workerId.isBlank() || now == null || lockExpiresAt == null
                || !lockExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException("valid audit anchor worker and lock are required");
        }
    }

    private void requireOne(int updated) {
        if (updated != 1) {
            throw new IllegalStateException("audit anchor claim ownership changed");
        }
    }

    private Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}

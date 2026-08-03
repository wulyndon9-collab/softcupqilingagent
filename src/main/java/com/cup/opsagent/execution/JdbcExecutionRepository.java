package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolIdempotency;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Repository
@Profile("postgres")
public class JdbcExecutionRepository implements ExecutionRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcExecutionRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public ExecutionRecord createOrGet(ExecutionRecord record) {
        try {
            jdbcTemplate.update("""
                            insert into execution_records (
                                execution_id, idempotency_key, lease_id, approval_id, trace_id, action_hash, tool_name,
                                canonical_arguments, idempotency, status, worker_id, lock_expires_at, heartbeat_at,
                                created_at, updated_at, started_at, completed_at, execution_success, verified,
                                failure_code, verification_reason, recovery_reason
                            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    record.executionId(), record.idempotencyKey(), record.leaseId(), record.approvalId(), record.traceId(),
                    record.actionHash(), record.toolName(), toJson(record.arguments()), record.idempotency().name(),
                    record.status().name(), record.workerId(), timestamp(record.lockExpiresAt()), timestamp(record.heartbeatAt()),
                    timestamp(record.createdAt()), timestamp(record.updatedAt()), timestamp(record.startedAt()),
                    timestamp(record.completedAt()), record.executionSuccess(), record.verified(), record.failureCode(),
                    record.verificationReason(), record.recoveryReason());
            return record;
        } catch (DataIntegrityViolationException duplicate) {
            return findByIdempotencyKey(record.idempotencyKey())
                    .or(() -> findByLeaseId(record.leaseId()))
                    .orElseThrow(() -> duplicate);
        }
    }

    @Override
    public Optional<ExecutionRecord> findById(String executionId) {
        return query("where execution_id = ?", executionId);
    }

    @Override
    public Optional<ExecutionRecord> findByIdempotencyKey(String idempotencyKey) {
        return query("where idempotency_key = ?", idempotencyKey);
    }

    private Optional<ExecutionRecord> findByLeaseId(String leaseId) {
        return query("where lease_id = ?", leaseId);
    }

    @Override
    public Optional<ExecutionRecord> claim(
            String executionId,
            String workerId,
            Instant now,
            Instant lockExpiresAt
    ) {
        int updated = jdbcTemplate.update("""
                        update execution_records
                        set status = 'CLAIMED', worker_id = ?, lock_expires_at = ?, heartbeat_at = ?, updated_at = ?, version = version + 1
                        where execution_id = ? and status = 'PENDING'
                        """,
                workerId, timestamp(lockExpiresAt), timestamp(now), timestamp(now), executionId);
        return updated == 1 ? findById(executionId) : Optional.empty();
    }

    @Override
    @Transactional
    public Optional<ExecutionRecord> claimNext(String workerId, Instant now, Instant lockExpiresAt) {
        record ClaimCandidate(String executionId) { }
        Optional<ClaimCandidate> next = jdbcTemplate.query("""
                        select execution_id from execution_records
                        where status = 'PENDING'
                        order by created_at, execution_id
                        limit 1 for update skip locked
                        """,
                (resultSet, rowNumber) -> new ClaimCandidate(resultSet.getString(1)))
                .stream().findFirst();
        return next.flatMap(candidate -> claim(candidate.executionId(), workerId, now, lockExpiresAt));
    }

    @Override
    public ExecutionRecord markRunning(String executionId, String workerId, Instant now) {
        int updated = jdbcTemplate.update("""
                        update execution_records
                        set status = 'RUNNING', started_at = ?, heartbeat_at = ?, updated_at = ?, version = version + 1
                        where execution_id = ? and status = 'CLAIMED' and worker_id = ?
                        """, timestamp(now), timestamp(now), timestamp(now), executionId, workerId);
        return requireUpdated(executionId, updated);
    }

    @Override
    public boolean heartbeat(String executionId, String workerId, Instant now, Instant lockExpiresAt) {
        return jdbcTemplate.update("""
                        update execution_records
                        set heartbeat_at = ?, lock_expires_at = ?, updated_at = ?, version = version + 1
                        where execution_id = ? and status = 'RUNNING' and worker_id = ?
                        """, timestamp(now), timestamp(lockExpiresAt), timestamp(now), executionId, workerId) == 1;
    }

    @Override
    public ExecutionRecord complete(
            String executionId,
            String workerId,
            ExecutionStatus terminalStatus,
            boolean executionSuccess,
            boolean verified,
            String failureCode,
            String verificationReason,
            Instant completedAt
    ) {
        if (!terminalStatus.terminal() || terminalStatus == ExecutionStatus.RECOVERY_REQUIRED) {
            throw new IllegalArgumentException("completion requires a non-recovery terminal status");
        }
        int updated = jdbcTemplate.update("""
                        update execution_records
                        set status = ?, execution_success = ?, verified = ?, failure_code = ?, verification_reason = ?,
                            completed_at = ?, updated_at = ?, lock_expires_at = null, version = version + 1
                        where execution_id = ? and status = 'RUNNING' and worker_id = ?
                        """, terminalStatus.name(), executionSuccess, verified, safe(failureCode), safe(verificationReason),
                timestamp(completedAt), timestamp(completedAt), executionId, workerId);
        return requireUpdated(executionId, updated);
    }

    @Override
    public ExecutionRecord markRecoveryRequired(
            String executionId,
            String workerId,
            String reason,
            Instant now
    ) {
        int updated = jdbcTemplate.update("""
                        update execution_records
                        set status = 'RECOVERY_REQUIRED', recovery_reason = ?, completed_at = ?, updated_at = ?,
                            lock_expires_at = null, version = version + 1
                        where execution_id = ?
                          and status in ('CLAIMED', 'RUNNING') and worker_id = ?
                        """, safe(reason), timestamp(now), timestamp(now), executionId, workerId);
        return requireUpdated(executionId, updated);
    }

    @Override
    @Transactional
    public ExecutionRecord requestCancellation(String executionId, String reason, Instant now) {
        int cancelled = jdbcTemplate.update("""
                        update execution_records
                        set status = 'CANCELLED', execution_success = false, verified = false,
                            failure_code = 'CANCELLED', verification_reason = ?, completed_at = ?, updated_at = ?,
                            lock_expires_at = null, version = version + 1
                        where execution_id = ? and status in ('PENDING', 'CLAIMED')
                        """, safe(reason), timestamp(now), timestamp(now), executionId);
        if (cancelled == 0) {
            jdbcTemplate.update("""
                            update execution_records
                            set status = 'RECOVERY_REQUIRED', execution_success = false, verified = false,
                                failure_code = 'CANCELLATION_UNCERTAIN', recovery_reason = ?, completed_at = ?,
                                updated_at = ?, version = version + 1
                            where execution_id = ? and status = 'RUNNING'
                            """, safe(reason), timestamp(now), timestamp(now), executionId);
        }
        return findById(executionId)
                .orElseThrow(() -> new java.util.NoSuchElementException("execution not found"));
    }

    @Override
    public ExecutionRecord resolveRecovery(
            String executionId,
            RecoveryResolution resolution,
            String resolvedBy,
            String reason,
            Instant now
    ) {
        String evidence = "resolution=" + resolution.name() + "; resolvedBy=" + resolvedBy + "; reason=" + reason;
        int updated = jdbcTemplate.update("""
                        update execution_records
                        set status = ?, execution_success = ?, verified = false,
                            failure_code = 'MANUAL_RECOVERY', verification_reason = ?, recovery_reason = ?,
                            completed_at = ?, updated_at = ?, lock_expires_at = null, version = version + 1
                        where execution_id = ? and status = 'RECOVERY_REQUIRED'
                          and (lock_expires_at is null or lock_expires_at <= ?)
                        """, resolution.status().name(), resolution.executionSuccess(),
                "manual recovery resolution; deterministic verification was not rerun", evidence,
                timestamp(now), timestamp(now), executionId, timestamp(now));
        return requireUpdated(executionId, updated);
    }

    @Override
    @Transactional
    public int recoverExpired(Instant now, Duration retryDelay) {
        int uncertain = jdbcTemplate.update("""
                        update execution_records
                        set status = 'RECOVERY_REQUIRED', recovery_reason = ?, completed_at = ?, updated_at = ?,
                            lock_expires_at = null, version = version + 1
                        where status in ('CLAIMED', 'RUNNING') and lock_expires_at <= ? and idempotency = 'NON_IDEMPOTENT'
                        """, "worker lock expired after a potentially irreversible operation", timestamp(now), timestamp(now), timestamp(now));
        int retryable = jdbcTemplate.update("""
                        update execution_records
                        set status = 'PENDING', worker_id = '', lock_expires_at = null, heartbeat_at = null,
                            updated_at = ?, version = version + 1
                        where status in ('CLAIMED', 'RUNNING') and lock_expires_at <= ? and idempotency <> 'NON_IDEMPOTENT'
                        """, timestamp(now), timestamp(now));
        return uncertain + retryable;
    }

    @Override
    public long countByStatus(ExecutionStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        Long count = jdbcTemplate.queryForObject(
                "select count(*) from execution_records where status = ?", Long.class, status.name());
        return count == null ? 0L : count;
    }

    private Optional<ExecutionRecord> query(String whereClause, Object... values) {
        return jdbcTemplate.query("""
                        select execution_id, idempotency_key, lease_id, approval_id, trace_id, action_hash, tool_name,
                               canonical_arguments, idempotency, status, worker_id, lock_expires_at, heartbeat_at,
                               created_at, updated_at, started_at, completed_at, execution_success, verified,
                               failure_code, verification_reason, recovery_reason
                        from execution_records
                        """ + whereClause, rowMapper(), values).stream().findFirst();
    }

    private RowMapper<ExecutionRecord> rowMapper() {
        return (resultSet, rowNumber) -> new ExecutionRecord(
                resultSet.getString("execution_id"), resultSet.getString("idempotency_key"),
                resultSet.getString("lease_id"), resultSet.getString("approval_id"), resultSet.getString("trace_id"),
                resultSet.getString("action_hash"), resultSet.getString("tool_name"),
                fromJson(resultSet.getString("canonical_arguments")),
                ToolIdempotency.valueOf(resultSet.getString("idempotency")),
                ExecutionStatus.valueOf(resultSet.getString("status")), resultSet.getString("worker_id"),
                instant(resultSet.getTimestamp("lock_expires_at")), instant(resultSet.getTimestamp("heartbeat_at")),
                instant(resultSet.getTimestamp("created_at")), instant(resultSet.getTimestamp("updated_at")),
                instant(resultSet.getTimestamp("started_at")), instant(resultSet.getTimestamp("completed_at")),
                nullableBoolean(resultSet, "execution_success"), nullableBoolean(resultSet, "verified"),
                resultSet.getString("failure_code"), resultSet.getString("verification_reason"),
                resultSet.getString("recovery_reason"));
    }

    private ExecutionRecord requireUpdated(String executionId, int updated) {
        if (updated != 1) {
            throw new IllegalStateException("execution state or worker ownership changed");
        }
        return findById(executionId).orElseThrow();
    }

    private Boolean nullableBoolean(java.sql.ResultSet resultSet, String column) throws java.sql.SQLException {
        boolean value = resultSet.getBoolean(column);
        return resultSet.wasNull() ? null : value;
    }

    private String toJson(Map<String, Object> arguments) {
        try {
            return objectMapper.writeValueAsString(arguments);
        } catch (Exception exception) {
            throw new IllegalArgumentException("failed to serialize execution arguments", exception);
        }
    }

    private Map<String, Object> fromJson(String arguments) {
        try {
            return objectMapper.readValue(arguments, MAP_TYPE);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to deserialize execution arguments", exception);
        }
    }

    private Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}

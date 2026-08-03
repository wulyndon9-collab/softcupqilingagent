package com.cup.opsagent.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Optional;

@Repository
@Profile("postgres")
public class JdbcMcpInvocationRepository implements McpInvocationRepository {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final boolean postgres;

    public JdbcMcpInvocationRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.postgres = isPostgres(jdbcTemplate);
    }

    @Override
    public CreateResult createOrGet(McpInvocation invocation) {
        int inserted;
        try {
            inserted = jdbcTemplate.update(postgres ? """
                    insert into mcp_invocations (
                        idempotency_key, session_ref, actor_id, tool_name, tool_version,
                        canonical_arguments, trace_id, approval_id, execution_id, status, result_json,
                        created_at, updated_at
                    ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict (idempotency_key) do nothing
                    """ : """
                    insert into mcp_invocations (
                        idempotency_key, session_ref, actor_id, tool_name, tool_version,
                        canonical_arguments, trace_id, approval_id, execution_id, status, result_json,
                        created_at, updated_at
                    ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    invocation.idempotencyKey(), invocation.sessionRef(), invocation.actorId(),
                    invocation.toolName(), invocation.toolVersion(), json(invocation.arguments()), invocation.traceId(),
                    invocation.approvalId(), invocation.executionId(), invocation.status().name(), json(invocation.result()),
                    Timestamp.from(invocation.createdAt()), Timestamp.from(invocation.updatedAt()));
        } catch (DataIntegrityViolationException duplicate) {
            if (postgres) {
                throw duplicate;
            }
            return new CreateResult(find(invocation.idempotencyKey()).orElseThrow(), false);
        }
        if (inserted == 1) {
            return new CreateResult(invocation, true);
        }
        if (inserted == 0) {
            return new CreateResult(find(invocation.idempotencyKey()).orElseThrow(), false);
        }
        throw new IllegalStateException("unexpected MCP invocation insert count: " + inserted);
    }

    private boolean isPostgres(JdbcTemplate template) {
        try (java.sql.Connection connection = java.util.Objects.requireNonNull(template.getDataSource()).getConnection()) {
            return "PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("could not identify MCP invocation database dialect", exception);
        }
    }

    @Override
    public Optional<McpInvocation> find(String idempotencyKey) {
        return query("where idempotency_key = ?", idempotencyKey);
    }

    @Override
    public Optional<McpInvocation> findByTrace(String traceId) {
        return query("where trace_id = ?", traceId);
    }

    @Override
    public List<McpInvocation> list(int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        return jdbcTemplate.query("""
                select idempotency_key, session_ref, actor_id, tool_name, tool_version,
                       canonical_arguments, trace_id, approval_id, execution_id, status, result_json,
                       created_at, updated_at
                from mcp_invocations
                order by updated_at desc, idempotency_key
                limit ?
                """, rowMapper(), limit);
    }

    private Optional<McpInvocation> query(String whereClause, Object... values) {
        return jdbcTemplate.query("""
                select idempotency_key, session_ref, actor_id, tool_name, tool_version,
                       canonical_arguments, trace_id, approval_id, execution_id, status, result_json,
                       created_at, updated_at
                from mcp_invocations
                """ + whereClause + " order by updated_at desc limit 1", rowMapper(), values).stream().findFirst();
    }

    private org.springframework.jdbc.core.RowMapper<McpInvocation> rowMapper() {
        return (rs, row) -> new McpInvocation(
                rs.getString("idempotency_key"), rs.getString("session_ref"),
                rs.getString("actor_id"), rs.getString("tool_name"), rs.getString("tool_version"),
                map(rs.getString("canonical_arguments")), rs.getString("trace_id"), rs.getString("approval_id"),
                rs.getString("execution_id"), McpInvocationStatus.valueOf(rs.getString("status")),
                map(rs.getString("result_json")), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    @Override
    public McpInvocation setApproval(String idempotencyKey, String approvalId, Instant updatedAt) {
        update("approval_id = ?, status = 'APPROVAL_REQUIRED'", approvalId, updatedAt, idempotencyKey);
        return find(idempotencyKey).orElseThrow();
    }

    @Override
    public McpInvocation setExecution(String idempotencyKey, String executionId, Instant updatedAt) {
        update("execution_id = ?, status = 'QUEUED'", executionId, updatedAt, idempotencyKey);
        return find(idempotencyKey).orElseThrow();
    }

    @Override
    public McpInvocation finish(String idempotencyKey, McpInvocationStatus status,
                                Map<String, Object> result, Instant updatedAt) {
        int changed = jdbcTemplate.update("""
                update mcp_invocations set status = ?, result_json = ?, updated_at = ?
                where idempotency_key = ?
                """, status.name(), json(result), Timestamp.from(updatedAt), idempotencyKey);
        requireChanged(changed);
        return find(idempotencyKey).orElseThrow();
    }

    private void update(String assignment, String value, Instant updatedAt, String idempotencyKey) {
        int changed = jdbcTemplate.update("update mcp_invocations set " + assignment
                        + ", updated_at = ? where idempotency_key = ?",
                value, Timestamp.from(updatedAt), idempotencyKey);
        requireChanged(changed);
    }

    private void requireChanged(int changed) {
        if (changed != 1) {
            throw new IllegalStateException("MCP invocation update conflict");
        }
    }

    private String json(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("MCP invocation JSON is invalid", exception);
        }
    }

    private Map<String, Object> map(String value) {
        try {
            return value == null || value.isBlank() ? Map.of() : objectMapper.readValue(value, MAP);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("stored MCP invocation JSON is invalid", exception);
        }
    }
}

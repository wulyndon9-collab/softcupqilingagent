package com.cup.opsagent.mcp;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Repository
@Profile("!postgres")
public class InMemoryMcpInvocationRepository implements McpInvocationRepository {
    private final ConcurrentHashMap<String, McpInvocation> invocations = new ConcurrentHashMap<>();

    @Override
    public CreateResult createOrGet(McpInvocation invocation) {
        McpInvocation existing = invocations.putIfAbsent(invocation.idempotencyKey(), invocation);
        return new CreateResult(existing == null ? invocation : existing, existing == null);
    }

    @Override
    public Optional<McpInvocation> find(String idempotencyKey) {
        return Optional.ofNullable(invocations.get(idempotencyKey));
    }

    @Override
    public Optional<McpInvocation> findByTrace(String traceId) {
        return invocations.values().stream()
                .filter(invocation -> invocation.traceId().equals(traceId))
                .findFirst();
    }

    @Override
    public List<McpInvocation> list(int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        return invocations.values().stream()
                .sorted(java.util.Comparator.comparing(McpInvocation::updatedAt).reversed()
                        .thenComparing(McpInvocation::idempotencyKey))
                .limit(limit)
                .toList();
    }

    @Override
    public McpInvocation setApproval(String idempotencyKey, String approvalId, Instant updatedAt) {
        return update(idempotencyKey, current -> new McpInvocation(
                current.idempotencyKey(), current.sessionRef(), current.actorId(),
                current.toolName(), current.toolVersion(), current.arguments(), current.traceId(), approvalId,
                current.executionId(), McpInvocationStatus.APPROVAL_REQUIRED, current.result(), current.createdAt(), updatedAt));
    }

    @Override
    public McpInvocation setExecution(String idempotencyKey, String executionId, Instant updatedAt) {
        return update(idempotencyKey, current -> new McpInvocation(
                current.idempotencyKey(), current.sessionRef(), current.actorId(),
                current.toolName(), current.toolVersion(), current.arguments(), current.traceId(), current.approvalId(),
                executionId, McpInvocationStatus.QUEUED, current.result(), current.createdAt(), updatedAt));
    }

    @Override
    public McpInvocation finish(String idempotencyKey, McpInvocationStatus status,
                                Map<String, Object> result, Instant updatedAt) {
        return update(idempotencyKey, current -> new McpInvocation(
                current.idempotencyKey(), current.sessionRef(), current.actorId(),
                current.toolName(), current.toolVersion(), current.arguments(), current.traceId(), current.approvalId(),
                current.executionId(), status, result, current.createdAt(), updatedAt));
    }

    private McpInvocation update(String key, java.util.function.Function<McpInvocation, McpInvocation> update) {
        McpInvocation value = invocations.computeIfPresent(key, (ignored, current) -> update.apply(current));
        if (value == null) {
            throw new IllegalStateException("MCP invocation not found");
        }
        return value;
    }

}

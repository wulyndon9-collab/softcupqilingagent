package com.cup.opsagent.mcp;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryMcpInvocationRepositoryTest {

    @Test
    void shouldCreateExactlyOneInvocationUnderConcurrency() throws Exception {
        InMemoryMcpInvocationRepository repository = new InMemoryMcpInvocationRepository();
        McpInvocation request = invocation("a".repeat(64), "trace-original");
        int callers = 32;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<McpInvocationRepository.CreateResult> results = java.util.Collections.synchronizedList(new ArrayList<>());
        try (var pool = Executors.newFixedThreadPool(callers)) {
            for (int index = 0; index < callers; index++) {
                int call = index;
                pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    results.add(repository.createOrGet(invocation(
                            "a".repeat(64), call == 0 ? "trace-original" : "trace-" + call)));
                    return null;
                });
            }
            ready.await();
            start.countDown();
        }

        assertThat(results).hasSize(callers);
        assertThat(results.stream().filter(McpInvocationRepository.CreateResult::created)).hasSize(1);
        assertThat(results).extracting(result -> result.invocation().traceId()).containsOnly(
                repository.find("a".repeat(64)).orElseThrow().traceId());
        assertThat(repository.createOrGet(invocation("a".repeat(64), "trace-late")).created()).isFalse();
    }

    private McpInvocation invocation(String key, String trace) {
        Instant now = Instant.parse("2026-07-14T00:00:00Z");
        return new McpInvocation(key, "b".repeat(64), "actor-1", "inspect_process", "1.0.0",
                Map.of("operation", "LIST"), trace, "", "", McpInvocationStatus.RECEIVED, Map.of(), now, now);
    }
}

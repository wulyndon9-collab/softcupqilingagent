package com.cup.opsagent.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:jdbc-mcp-idempotency;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@ActiveProfiles("postgres")
class JdbcMcpInvocationRepositoryTest {

    @Autowired
    private JdbcMcpInvocationRepository repository;

    @Test
    void shouldUseConflictSafeInsertUnderConcurrency() throws Exception {
        String key = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(UUID.randomUUID().toString().getBytes()));
        int callers = 16;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<McpInvocationRepository.CreateResult> results = java.util.Collections.synchronizedList(new ArrayList<>());
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(callers)) {
            for (int index = 0; index < callers; index++) {
                int call = index;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    results.add(repository.createOrGet(invocation(key, "trace-" + call)));
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (java.util.concurrent.Future<?> future : futures) {
                future.get();
            }
        }

        assertThat(results).hasSize(callers);
        assertThat(results.stream().filter(McpInvocationRepository.CreateResult::created)).hasSize(1);
        String storedTrace = repository.find(key).orElseThrow().traceId();
        assertThat(results).extracting(result -> result.invocation().traceId()).containsOnly(storedTrace);
        assertThat(repository.findByTrace(storedTrace)).isPresent();
    }

    private McpInvocation invocation(String key, String trace) {
        Instant now = Instant.now();
        return new McpInvocation(key, "b".repeat(64), "actor-a",
                "inspect_resources", "1.0.0", Map.of("operation", "LOAD"), trace,
                "", "", McpInvocationStatus.RECEIVED, Map.of(), now, now);
    }
}

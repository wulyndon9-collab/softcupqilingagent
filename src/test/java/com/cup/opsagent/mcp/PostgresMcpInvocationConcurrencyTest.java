package com.cup.opsagent.mcp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("postgres")
@Testcontainers(disabledWithoutDocker = true)
class PostgresMcpInvocationConcurrencyTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.4-alpine")
            .withDatabaseName("safeops_mcp_test")
            .withUsername("safeops")
            .withPassword("test-only-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "24");
    }

    @Autowired
    private JdbcMcpInvocationRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from mcp_invocations");
    }

    @Test
    void concurrentIdenticalCallsCreateOneDurableInvocation() throws Exception {
        int callers = 32;
        String key = sha256(UUID.randomUUID().toString());
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<McpInvocationRepository.CreateResult> results = Collections.synchronizedList(new ArrayList<>());
        List<Future<?>> futures = new ArrayList<>();

        try (var pool = Executors.newFixedThreadPool(callers)) {
            for (int index = 0; index < callers; index++) {
                int contender = index;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    results.add(repository.createOrGet(invocation(key, "trace-" + contender)));
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        }

        assertThat(results).hasSize(callers);
        assertThat(results.stream().filter(McpInvocationRepository.CreateResult::created)).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from mcp_invocations where idempotency_key = ?",
                Integer.class, key)).isEqualTo(1);
        String durableTrace = repository.find(key).orElseThrow().traceId();
        assertThat(results).extracting(result -> result.invocation().traceId()).containsOnly(durableTrace);
    }

    private McpInvocation invocation(String key, String traceId) {
        Instant now = Instant.now();
        return new McpInvocation(key, "b".repeat(64), "actor-a",
                "inspect_resources", "1.0.0", Map.of("operation", "LOAD"), traceId,
                "", "", McpInvocationStatus.RECEIVED, Map.of(), now, now);
    }

    private String sha256(String value) throws Exception {
        return java.util.HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}

package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;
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

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("postgres")
@Testcontainers(disabledWithoutDocker = true)
class PostgresApprovalConcurrencyTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.4-alpine")
            .withDatabaseName("safeops_test")
            .withUsername("safeops")
            .withPassword("test-only-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
    }

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from execution_records");
        jdbcTemplate.update("delete from execution_leases");
        jdbcTemplate.update("delete from approval_records");
    }

    @Test
    void oneHundredConcurrentApproversIssueExactlyOneLease() throws Exception {
        ApprovalRecord approval = requestApproval("approve-race");

        AtomicInteger successes = race(100, index ->
                approvalService.approve(approval.approvalId(), "approver-" + index));

        assertThat(successes).hasValue(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from execution_leases where approval_id = ?", Integer.class, approval.approvalId()))
                .isEqualTo(1);
        assertThat(approvalService.findApproval(approval.approvalId())).get()
                .extracting(ApprovalRecord::status).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void approveRejectCollisionHasOneWinnerAndOneLegalTerminalState() throws Exception {
        ApprovalRecord approval = requestApproval("decision-race");

        AtomicInteger successes = race(100, index -> {
            if (index % 2 == 0) {
                approvalService.approve(approval.approvalId(), "approver-" + index);
            } else {
                approvalService.reject(approval.approvalId(), "rejecter-" + index);
            }
        });

        assertThat(successes).hasValue(1);
        assertThat(approvalService.findApproval(approval.approvalId())).get()
                .extracting(ApprovalRecord::status)
                .isIn(ApprovalStatus.APPROVED, ApprovalStatus.REJECTED);
    }

    @Test
    void oneHundredLeaseConsumersProduceOneConsumedTransition() throws Exception {
        ApprovalRecord approval = requestApproval("consume-race");
        ExecutionLease lease = approvalService.approve(approval.approvalId(), "approver-1");

        AtomicInteger successes = race(100, index -> approvalService.consumeLease(
                lease.leaseId(), "restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM));

        assertThat(successes).hasValue(1);
        assertThat(approvalService.findApproval(approval.approvalId())).get()
                .extracting(ApprovalRecord::status).isEqualTo(ApprovalStatus.CONSUMED);
    }

    private ApprovalRecord requestApproval(String suffix) {
        return approvalService.requestApproval(
                "trace-" + suffix, "step-1", "requester-1", "restart_service",
                Map.of("serviceName", "nginx"), RiskLevel.MEDIUM, "requires approval");
    }

    private AtomicInteger race(int contenders, ThrowingOperation operation) throws Exception {
        AtomicInteger successes = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(contenders);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(contenders);
        try {
            for (int index = 0; index < contenders; index++) {
                int contender = index;
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        operation.run(contender);
                        successes.incrementAndGet();
                    } catch (IllegalStateException ignored) {
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }
        return successes;
    }

    @FunctionalInterface
    private interface ThrowingOperation {
        void run(int index);
    }
}

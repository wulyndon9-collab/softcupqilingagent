package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApprovalServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-29T10:00:00Z");

    @Test
    void shouldCreatePendingApprovalWithStableActionHash() {
        ApprovalService service = serviceAt(NOW);

        ApprovalRecord record = service.requestApproval(
                "trace-1",
                "step-1",
                "requester-1",
                "restart_service",
                Map.of("serviceName", "nginx"),
                RiskLevel.MEDIUM,
                "requires approval"
        );

        assertThat(record.status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(record.actionHash()).isEqualTo(ActionHasher.hash("restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM));
        assertThat(record.expiresAt()).isAfter(record.createdAt());
        assertThat(service.findApproval(record.approvalId())).contains(record);
    }

    @Test
    void shouldKeepActionHashStableWhenArgumentOrderChanges() {
        String first = ActionHasher.hash("restart_service", Map.of("serviceName", "nginx", "mode", "safe"), RiskLevel.MEDIUM);
        String second = ActionHasher.hash("restart_service", Map.of("mode", "safe", "serviceName", "nginx"), RiskLevel.MEDIUM);

        assertThat(first).isEqualTo(second);
    }

    @Test
    void shouldChangeActionHashWhenArgumentsChange() {
        String original = ActionHasher.hash("restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM);
        String tampered = ActionHasher.hash("restart_service", Map.of("serviceName", "mysql"), RiskLevel.MEDIUM);

        assertThat(original).isNotEqualTo(tampered);
    }

    @Test
    void shouldApprovePendingApprovalAndIssueLease() {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);

        ExecutionLease lease = service.approve(record.approvalId(), "admin");

        ApprovalRecord approved = service.findApproval(record.approvalId()).orElseThrow();
        assertThat(approved.status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.decidedBy()).isEqualTo("admin");
        assertThat(lease.approvalId()).isEqualTo(record.approvalId());
        assertThat(lease.actionHash()).isEqualTo(record.actionHash());
        assertThat(lease.consumed()).isFalse();
        assertThat(lease.expiresAt()).isEqualTo(NOW.plusSeconds(10 * 60));
    }

    @Test
    void shouldRejectPendingApproval() {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);

        ApprovalRecord rejected = service.reject(record.approvalId(), "admin");

        assertThat(rejected.status()).isEqualTo(ApprovalStatus.REJECTED);
        assertThatThrownBy(() -> service.approve(record.approvalId(), "admin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("approval is not pending");
    }

    @Test
    void shouldConsumeLeaseOnlyOnce() {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);
        ExecutionLease lease = service.approve(record.approvalId(), "admin");

        ExecutionLease consumed = service.consumeLease(lease.leaseId(), "restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM);

        assertThat(consumed.consumed()).isTrue();
        assertThat(service.findApproval(record.approvalId()).orElseThrow().status()).isEqualTo(ApprovalStatus.CONSUMED);
        assertThatThrownBy(() -> service.consumeLease(lease.leaseId(), "restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been consumed");
    }

    @Test
    void shouldAllowOnlyOneConcurrentLeaseConsumer() throws Exception {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);
        ExecutionLease lease = service.approve(record.approvalId(), "admin");
        int contenders = 50;
        AtomicInteger successes = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(contenders);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(contenders);
        try {
            for (int index = 0; index < contenders; index++) {
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        service.consumeLease(lease.leaseId(), "restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM);
                        successes.incrementAndGet();
                    } catch (IllegalStateException ignored) {
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }

        assertThat(successes).hasValue(1);
        assertThat(service.findLease(lease.leaseId())).get().extracting(ExecutionLease::consumed).isEqualTo(true);
    }

    @Test
    void shouldCanonicalizeEquivalentNumericRepresentationsAndNestedObjectOrder() {
        String integerHash = ActionHasher.hash(
                "restart_service",
                Map.of("attempts", 1, "nested", Map.of("b", List.of(2.0, "麒麟"), "a", true)),
                RiskLevel.MEDIUM
        );
        String decimalHash = ActionHasher.hash(
                "restart_service",
                Map.of("nested", Map.of("a", true, "b", List.of(2, "麒麟")), "attempts", 1.0),
                RiskLevel.MEDIUM
        );

        assertThat(integerHash).isEqualTo(decimalHash);
    }

    @Test
    void shouldKeepArrayOrderAndUnicodeSemanticsInActionHash() {
        String original = ActionHasher.hash("tool", Map.of("values", List.of("é", "a")), RiskLevel.LOW);
        String reordered = ActionHasher.hash("tool", Map.of("values", List.of("a", "é")), RiskLevel.LOW);
        String differentUnicode = ActionHasher.hash("tool", Map.of("values", List.of("e\u0301", "a")), RiskLevel.LOW);

        assertThat(original).isNotEqualTo(reordered);
        assertThat(original).isNotEqualTo(differentUnicode);
    }

    @Test
    void shouldRejectNonFiniteNumbersInsteadOfHashingRuntimeSpecificText() {
        assertThatThrownBy(() -> ActionHasher.hash("tool", Map.of("value", Double.NaN), RiskLevel.LOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void shouldAllowOnlyOneOfOneHundredConcurrentApprovers() throws Exception {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);
        int contenders = 100;
        AtomicInteger successes = race(contenders, index -> service.approve(record.approvalId(), "approver-" + index));

        assertThat(successes).hasValue(1);
        assertThat(service.findApproval(record.approvalId())).get()
                .extracting(ApprovalRecord::status)
                .isEqualTo(ApprovalStatus.APPROVED);
        assertThat(service.listApprovals()).hasSize(1);
    }

    @Test
    void concurrentApproveAndRejectMustProduceOneLegalDecision() throws Exception {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);
        AtomicInteger successes = race(100, index -> {
            if (index % 2 == 0) {
                service.approve(record.approvalId(), "approver-" + index);
            } else {
                service.reject(record.approvalId(), "rejecter-" + index);
            }
        });

        assertThat(successes).hasValue(1);
        assertThat(service.findApproval(record.approvalId())).get()
                .extracting(ApprovalRecord::status)
                .isIn(ApprovalStatus.APPROVED, ApprovalStatus.REJECTED);
    }

    @Test
    void shouldRejectLeaseConsumptionWhenActionIsTampered() {
        ApprovalService service = serviceAt(NOW);
        ApprovalRecord record = requestRestartApproval(service);
        ExecutionLease lease = service.approve(record.approvalId(), "admin");

        assertThatThrownBy(() -> service.consumeLease(lease.leaseId(), "restart_service", Map.of("serviceName", "mysql"), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("action hash mismatch");
        assertThat(service.findApproval(record.approvalId()).orElseThrow().status()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void shouldRejectExpiredApprovalWhenApproving() {
        MutableClock clock = new MutableClock(NOW);
        ApprovalService service = new ApprovalService(clock);
        ApprovalRecord record = requestRestartApproval(service);
        clock.setInstant(NOW.plusSeconds(16 * 60));

        assertThatThrownBy(() -> service.approve(record.approvalId(), "admin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("approval has expired");
        assertThat(service.findApproval(record.approvalId()).orElseThrow().status()).isEqualTo(ApprovalStatus.EXPIRED);
    }

    @Test
    void shouldRejectExpiredLeaseConsumption() {
        MutableClock clock = new MutableClock(NOW);
        ApprovalService service = new ApprovalService(clock);
        ApprovalRecord record = requestRestartApproval(service);
        ExecutionLease lease = service.approve(record.approvalId(), "admin");
        clock.setInstant(NOW.plusSeconds(11 * 60));

        assertThatThrownBy(() -> service.consumeLease(lease.leaseId(), "restart_service", Map.of("serviceName", "nginx"), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("execution lease has expired");
    }

    private ApprovalRecord requestRestartApproval(ApprovalService service) {
        return service.requestApproval(
                "trace-1",
                "step-1",
                "requester-1",
                "restart_service",
                Map.of("serviceName", "nginx"),
                RiskLevel.MEDIUM,
                "requires approval"
        );
    }

    private AtomicInteger race(int contenders, ThrowingIntOperation operation) throws Exception {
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
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }
        return successes;
    }

    @FunctionalInterface
    private interface ThrowingIntOperation {
        void run(int index);
    }

    private ApprovalService serviceAt(Instant instant) {
        return new ApprovalService(Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void setInstant(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

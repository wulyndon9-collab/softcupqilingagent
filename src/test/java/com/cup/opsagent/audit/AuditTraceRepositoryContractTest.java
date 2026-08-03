package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

abstract class AuditTraceRepositoryContractTest {

    protected abstract AuditTraceRepository repository();

    @Test
    void shouldSaveAndFindTrace() {
        AuditTraceRepository repository = repository();
        AuditTrace trace = trace("trace-1", "检查系统负载");

        repository.save(trace);

        AuditTrace saved = repository.findByTraceId("trace-1").orElseThrow();
        assertSameTrace(saved, trace);
    }

    @Test
    void shouldReturnEmptyWhenTraceDoesNotExist() {
        assertThat(repository().findByTraceId("missing-trace")).isEmpty();
    }

    @Test
    void shouldListSavedTraces() {
        AuditTraceRepository repository = repository();
        AuditTrace first = trace("trace-1", "检查系统负载");
        AuditTrace second = trace("trace-2", "查看端口");

        repository.save(first);
        repository.save(second);

        assertThat(repository.findAll()).extracting(AuditTrace::getTraceId).containsExactlyInAnyOrder("trace-1", "trace-2");
    }

    @Test
    void shouldPageTracesGlobally() {
        AuditTraceRepository repository = repository();
        repository.save(new AuditTrace("trace-page-1", "one"));
        repository.save(new AuditTrace("trace-page-2", "two"));
        repository.save(new AuditTrace("trace-page-3", "three"));

        assertThat(repository.count()).isEqualTo(3);
        assertThat(repository.findAll(0, 2)).hasSize(2);
        assertThat(repository.findAll(2, 2)).hasSize(1);
    }

    @Test
    void shouldOverwriteTraceWithSameId() {
        AuditTraceRepository repository = repository();
        AuditTrace running = trace("trace-1", "检查系统负载");
        AuditTrace finished = trace("trace-1", "检查系统负载");
        finished.finish("COMPLETED", "系统负载正常");

        repository.save(running);
        repository.save(finished);

        AuditTrace saved = repository.findByTraceId("trace-1").orElseThrow();
        assertSameTrace(saved, finished);
        assertThat(saved.getStatus()).isEqualTo("COMPLETED");
    }

    @RepeatedTest(5)
    void concurrentAppendsReceiveOneContinuousSignedSequence() throws Exception {
        AuditTraceRepository repository = repository();
        repository.save(new AuditTrace("trace-concurrent", "concurrent append"));
        LocalAuditKeyProvider keyProvider = new LocalAuditKeyProvider(
                "test-key", "test-only-audit-signing-key-0000000001");
        try (var executor = Executors.newFixedThreadPool(12)) {
            var tasks = java.util.stream.IntStream.range(0, 50)
                    .<Callable<AuditEvent>>mapToObj(index -> () -> repository.append(
                            "trace-concurrent",
                            AuditEvent.success("trace-concurrent", AuditEventType.PLAN_GENERATED, Map.of("index", index)),
                            keyProvider))
                    .toList();
            executor.invokeAll(tasks).forEach(future -> {
                try {
                    future.get();
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }

        AuditTrace saved = repository.findByTraceId("trace-concurrent").orElseThrow();
        assertThat(saved.getEvents()).hasSize(50);
        assertThat(saved.getEvents()).extracting(AuditEvent::sequence)
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, 50).boxed().toList());
        AuditIntegrityResult integrity = new AuditIntegrityService(
                new AuditLogService(repository, keyProvider), keyProvider)
                .check("trace-concurrent");
        assertThat(integrity.valid())
                .withFailMessage("concurrent audit chain is invalid: %s", integrity.failureReason())
                .isTrue();
    }

    protected AuditTrace trace(String traceId, String userInput) {
        AuditTrace trace = new AuditTrace(traceId, userInput);
        trace.addEvent(AuditEvent.success(traceId, AuditEventType.RECEIVE_REQUEST, Map.of("userInput", userInput)));
        return trace;
    }

    private void assertSameTrace(AuditTrace actual, AuditTrace expected) {
        assertThat(actual.getTraceId()).isEqualTo(expected.getTraceId());
        assertThat(actual.getUserInput()).isEqualTo(expected.getUserInput());
        assertThat(actual.getStatus()).isEqualTo(expected.getStatus());
        assertThat(actual.getFinalAnswer()).isEqualTo(expected.getFinalAnswer());
        assertThat(actual.getEvents()).hasSize(expected.getEvents().size());
        assertThat(actual.getEvents()).extracting(AuditEvent::eventType)
                .containsExactlyElementsOf(expected.getEvents().stream().map(AuditEvent::eventType).toList());
        assertThat(actual.hasValidHashChain()).isTrue();
    }
}

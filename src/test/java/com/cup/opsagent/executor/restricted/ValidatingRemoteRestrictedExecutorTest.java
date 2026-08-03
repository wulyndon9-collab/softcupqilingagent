package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolExecutionFailureCode;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ValidatingRemoteRestrictedExecutorTest {

    private static final Instant NOW = Instant.parse("2026-07-14T12:00:00Z");
    private static final String HOST = "host-0123456789abcdef01234567";

    @Test
    void acceptsOnlySignedEvidenceBoundToTheCompleteRequest() {
        RestrictedExecutionRequest request = request("execution-1", HOST);
        RemoteRestrictedExecutionResponse response = response(request, result(request));
        ValidatingRemoteRestrictedExecutor executor = executor(ignored -> response, ignored -> true);

        ToolExecutionResult actual = executor.execute(request);

        assertThat(actual.success()).isTrue();
        assertThat(actual.evidenceHash()).hasSize(64);
        assertThat(executor.executorType()).isEqualTo("remote-validated");
    }

    @Test
    void rejectsInvalidRequestBeforeCallingTransport() {
        AtomicInteger calls = new AtomicInteger();
        RestrictedExecutionRequest valid = request("execution-1", HOST);
        RestrictedExecutionRequest tampered = new RestrictedExecutionRequest(
                valid.operationId(), valid.toolName(), valid.toolVersion(), valid.arguments(), valid.riskLevel(),
                "0".repeat(64), valid.hostId(), valid.executionId(), valid.expiresAt(),
                valid.capability(), valid.timeoutMs(), valid.outputLimitBytes());
        ValidatingRemoteRestrictedExecutor executor = executor(request -> {
            calls.incrementAndGet();
            return response(request, result(request));
        }, ignored -> true);

        ToolExecutionResult actual = executor.execute(tampered);

        assertThat(actual.success()).isFalse();
        assertThat(actual.failureCode()).isEqualTo(ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED);
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsOperationToolAndRiskConfusionBeforeTransport() {
        AtomicInteger calls = new AtomicInteger();
        Map<String, Object> arguments = Map.of("operation", "LOAD");
        RestrictedExecutionRequest confused = new RestrictedExecutionRequest(
                RestrictedOperationId.SERVICE_RESTART, "inspect_resources", "1.0.0", arguments, RiskLevel.LOW,
                ActionHasher.hash("inspect_resources", arguments, RiskLevel.LOW), HOST, "execution-1",
                NOW.plusSeconds(60), "capability-0123456789", 5_000, 1_024);
        ValidatingRemoteRestrictedExecutor executor = executor(ignored -> {
            calls.incrementAndGet();
            return null;
        }, ignored -> true);

        ToolExecutionResult actual = executor.execute(confused);

        assertThat(actual.success()).isFalse();
        assertThat(actual.failureCode()).isEqualTo(ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED);
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsMismatchedBindingBadSignatureAndOversizedOutput() {
        RestrictedExecutionRequest request = request("execution-1", HOST);
        RemoteRestrictedExecutionResponse wrongHost = new RemoteRestrictedExecutionResponse(
                "host-other", request.executionId(), request.toolName(), request.toolVersion(),
                request.actionHash(), result(request), "s".repeat(64));
        assertRejected(request, wrongHost, ignored -> true);

        RemoteRestrictedExecutionResponse badSignature = new RemoteRestrictedExecutionResponse(
                request.hostId(), request.executionId(), request.toolName(), request.toolVersion(),
                request.actionHash(), result(request), "short");
        assertRejected(request, badSignature, ignored -> true);

        ToolExecutionResult oversized = new ToolExecutionResult(
                request.toolName(), true, "x".repeat(request.outputLimitBytes() + 1), "", 0, 1, NOW,
                null, Map.of(), false, true, "a".repeat(64), request.hostId());
        assertRejected(request, response(request, oversized), ignored -> true);
        assertRejected(request, response(request, result(request)), ignored -> false);
    }

    private void assertRejected(
            RestrictedExecutionRequest request,
            RemoteRestrictedExecutionResponse response,
            RemoteEvidenceVerifier verifier
    ) {
        ToolExecutionResult actual = executor(ignored -> response, verifier).execute(request);
        assertThat(actual.success()).isFalse();
        assertThat(actual.failureCode()).isEqualTo(ToolExecutionFailureCode.OUTPUT_PARSE_FAILED);
    }

    private ValidatingRemoteRestrictedExecutor executor(
            RemoteRestrictedExecutorTransport transport,
            RemoteEvidenceVerifier verifier
    ) {
        return new ValidatingRemoteRestrictedExecutor(transport, verifier, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private RestrictedExecutionRequest request(String executionId, String hostId) {
        Map<String, Object> arguments = Map.of("operation", "LOAD");
        return new RestrictedExecutionRequest(
                RestrictedOperationId.RESOURCE_LOAD, "inspect_resources", "1.0.0", arguments, RiskLevel.LOW,
                ActionHasher.hash("inspect_resources", arguments, RiskLevel.LOW), hostId, executionId,
                NOW.plusSeconds(60), "", 5_000, 1_024);
    }

    private ToolExecutionResult result(RestrictedExecutionRequest request) {
        return new ToolExecutionResult(request.toolName(), true, "ok", "", 0, 1, NOW, null,
                Map.of("evidence", "fixture"), false, true, "a".repeat(64), request.hostId());
    }

    private RemoteRestrictedExecutionResponse response(
            RestrictedExecutionRequest request,
            ToolExecutionResult result
    ) {
        return new RemoteRestrictedExecutionResponse(
                request.hostId(), request.executionId(), request.toolName(), request.toolVersion(),
                request.actionHash(), result, "s".repeat(64));
    }
}

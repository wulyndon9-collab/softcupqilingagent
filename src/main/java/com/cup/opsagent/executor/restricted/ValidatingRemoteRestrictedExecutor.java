package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.tool.core.ToolExecutionFailureCode;
import com.cup.opsagent.tool.core.ToolExecutionResult;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Fail-closed client gateway for a deployment-supplied remote executor transport. This class validates both the
 * outbound capability request and the signed response binding; it deliberately contains no network credentials.
 */
public final class ValidatingRemoteRestrictedExecutor implements RemoteRestrictedExecutor {

    private final RemoteRestrictedExecutorTransport transport;
    private final RemoteEvidenceVerifier evidenceVerifier;
    private final Clock clock;

    public ValidatingRemoteRestrictedExecutor(
            RemoteRestrictedExecutorTransport transport,
            RemoteEvidenceVerifier evidenceVerifier
    ) {
        this(transport, evidenceVerifier, Clock.systemUTC());
    }

    ValidatingRemoteRestrictedExecutor(
            RemoteRestrictedExecutorTransport transport,
            RemoteEvidenceVerifier evidenceVerifier,
            Clock clock
    ) {
        this.transport = java.util.Objects.requireNonNull(transport, "transport");
        this.evidenceVerifier = java.util.Objects.requireNonNull(evidenceVerifier, "evidenceVerifier");
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
    }

    @Override
    public ToolExecutionResult execute(RestrictedExecutionRequest request) {
        Instant started = clock.instant();
        boolean privileged = request != null && request.operationId() == RestrictedOperationId.SERVICE_RESTART;
        String rejected = RestrictedExecutionRequestValidator.validate(request, started, privileged);
        if (rejected != null) {
            return failure(request == null ? "restricted_operation" : request.toolName(), rejected, started,
                    ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED);
        }
        RemoteRestrictedExecutionResponse response;
        try {
            response = transport.execute(request);
        } catch (RuntimeException exception) {
            return failure(request.toolName(), "remote restricted executor is unavailable", started,
                    ToolExecutionFailureCode.PROCESS_START_FAILED);
        }
        if (!validBinding(request, response) || !validResult(request, response)
                || !validSignature(response) || !safeVerify(response)) {
            return failure(request.toolName(), "remote executor evidence binding or signature is invalid", started,
                    ToolExecutionFailureCode.OUTPUT_PARSE_FAILED);
        }
        return response.result();
    }

    @Override
    public String executorType() {
        return "remote-validated";
    }

    private boolean validBinding(RestrictedExecutionRequest request, RemoteRestrictedExecutionResponse response) {
        return response != null
                && request.hostId().equals(response.hostId())
                && request.executionId().equals(response.executionId())
                && request.toolName().equals(response.toolName())
                && request.toolVersion().equals(response.toolVersion())
                && request.actionHash().equals(response.actionHash());
    }

    private boolean validResult(RestrictedExecutionRequest request, RemoteRestrictedExecutionResponse response) {
        ToolExecutionResult result = response.result();
        if (result == null || !request.toolName().equals(result.toolName()) || !request.hostId().equals(result.hostId())
                || result.executedAt().isAfter(request.expiresAt())
                || result.executedAt().isAfter(clock.instant().plusSeconds(60))) {
            return false;
        }
        if (result.stdout().getBytes(StandardCharsets.UTF_8).length > request.outputLimitBytes()
                || result.stderr().getBytes(StandardCharsets.UTF_8).length > Math.min(request.outputLimitBytes(), 8192)) {
            return false;
        }
        return !result.success() || result.evidenceHash().matches("^[a-f0-9]{64}$");
    }

    private boolean validSignature(RemoteRestrictedExecutionResponse response) {
        String signature = response.evidenceSignature();
        return signature != null && signature.matches("^[A-Za-z0-9_+/=-]{32,4096}$");
    }

    private boolean safeVerify(RemoteRestrictedExecutionResponse response) {
        try {
            return evidenceVerifier.verify(response);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private ToolExecutionResult failure(
            String toolName,
            String reason,
            Instant started,
            ToolExecutionFailureCode code
    ) {
        Instant now = clock.instant();
        return new ToolExecutionResult(toolName, false, "", reason, null,
                Math.max(0, Duration.between(started, now).toMillis()), now, code);
    }
}

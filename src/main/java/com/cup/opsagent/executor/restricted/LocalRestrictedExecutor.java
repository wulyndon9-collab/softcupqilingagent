package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.executor.ProcessBuilderProcessLauncher;
import com.cup.opsagent.executor.ProcessLauncher;
import com.cup.opsagent.os.OperatingSystemCapabilities;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.planner.llm.provider.LlmSafeLogSanitizer;
import com.cup.opsagent.tool.core.ToolExecutionFailureCode;
import com.cup.opsagent.tool.core.ToolExecutionResult;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public final class LocalRestrictedExecutor implements RestrictedExecutor {

    private static final Set<String> DENIED_EXECUTABLES = Set.of("sh", "bash", "zsh", "dash", "sudo", "su");

    private final OperatingSystemCapabilityDetector detector;
    private final RestrictedOperationCatalog catalog;
    private final Clock clock;
    private final ProcessLauncher processLauncher;
    private final Semaphore concurrency = new Semaphore(8, true);

    public LocalRestrictedExecutor(
            OperatingSystemCapabilityDetector detector,
            RestrictedOperationCatalog catalog
    ) {
        this(detector, catalog, Clock.systemUTC(), new ProcessBuilderProcessLauncher());
    }

    LocalRestrictedExecutor(
            OperatingSystemCapabilityDetector detector,
            RestrictedOperationCatalog catalog,
            Clock clock
    ) {
        this(detector, catalog, clock, new ProcessBuilderProcessLauncher());
    }

    LocalRestrictedExecutor(
            OperatingSystemCapabilityDetector detector,
            RestrictedOperationCatalog catalog,
            Clock clock,
            ProcessLauncher processLauncher
    ) {
        this.detector = detector;
        this.catalog = catalog;
        this.clock = clock;
        this.processLauncher = processLauncher;
    }

    @Override
    public ToolExecutionResult execute(RestrictedExecutionRequest request) {
        Instant started = clock.instant();
        boolean privileged = request != null && request.operationId() != null && catalog.privileged(request.operationId());
        String rejection = RestrictedExecutionRequestValidator.validate(request, started, privileged);
        if (rejection != null) {
            return failure(request == null ? "restricted_operation" : request.toolName(), rejection, started,
                    ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED, "");
        }
        OperatingSystemCapabilities capabilities = detector.capabilities();
        if (!capabilities.hostId().equals(request.hostId())) {
            return failure(request.toolName(), "restricted request host mismatch", started,
                    ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED, capabilities.hostId());
        }
        if (catalog.privileged(request.operationId())) {
            return failure(request.toolName(), "local restricted executor refuses privileged operations", started,
                    ToolExecutionFailureCode.PERMISSION_DENIED, capabilities.hostId());
        }

        RestrictedCommandPlan plan;
        try {
            plan = catalog.build(request.operationId(), request.arguments(), capabilities);
        } catch (CapabilityUnavailableException exception) {
            return failure(request.toolName(), "required OS capability is unavailable", started,
                    ToolExecutionFailureCode.CAPABILITY_UNAVAILABLE, capabilities.hostId());
        } catch (IllegalArgumentException exception) {
            return failure(request.toolName(), "restricted operation arguments were rejected", started,
                    ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED, capabilities.hostId());
        }
        if (!safeExecutable(plan.argv().getFirst())) {
            return failure(request.toolName(), "restricted command is not an approved absolute executable", started,
                    ToolExecutionFailureCode.RESTRICTED_REQUEST_REJECTED, capabilities.hostId());
        }
        if (!concurrency.tryAcquire()) {
            return failure(request.toolName(), "restricted executor concurrency limit reached", started,
                    ToolExecutionFailureCode.EXECUTION_CONCURRENCY_LIMIT_REACHED, capabilities.hostId());
        }
        try {
            return launch(request, plan, capabilities, started);
        } finally {
            concurrency.release();
        }
    }

    @Override
    public String executorType() {
        return "local-read-only";
    }

    private ToolExecutionResult launch(
            RestrictedExecutionRequest request,
            RestrictedCommandPlan plan,
            OperatingSystemCapabilities capabilities,
            Instant started
    ) {
        Process process = null;
        try {
            process = processLauncher.start(plan.argv());
            Process current = process;
            CompletableFuture<BoundedOutput> stdoutFuture = CompletableFuture.supplyAsync(
                    () -> readLimited(current.getInputStream(), request.outputLimitBytes()));
            CompletableFuture<BoundedOutput> stderrFuture = CompletableFuture.supplyAsync(
                    () -> readLimited(current.getErrorStream(), Math.min(request.outputLimitBytes(), 8192)));
            if (!current.waitFor(request.timeoutMs(), TimeUnit.MILLISECONDS)) {
                terminateTree(current);
                return failure(request.toolName(), "restricted operation timed out", started,
                        ToolExecutionFailureCode.COMMAND_TIMEOUT, capabilities.hostId());
            }
            BoundedOutput rawOut = stdoutFuture.join();
            BoundedOutput rawErr = stderrFuture.join();
            String stdout = LlmSafeLogSanitizer.redactSecrets(rawOut.text());
            String stderr = LlmSafeLogSanitizer.redactSecrets(rawErr.text());
            boolean redacted = !stdout.equals(rawOut.text()) || !stderr.equals(rawErr.text());
            List<String> records = structuredRecords(request, stdout);
            Instant collectedAt = clock.instant();
            String evidenceHash = evidenceHash(request, capabilities.hostId(), records, collectedAt);
            Map<String, Object> evidence = evidence(
                    request, capabilities.hostId(), records, collectedAt,
                    rawOut.truncated() || rawErr.truncated(), redacted, evidenceHash);
            int exitCode = current.exitValue();
            ToolExecutionFailureCode failureCode = exitCode == 0 ? null
                    : permissionDenied(stderr) ? ToolExecutionFailureCode.PERMISSION_DENIED : ToolExecutionFailureCode.OUTPUT_PARSE_FAILED;
            return new ToolExecutionResult(
                    request.toolName(), exitCode == 0, stdout, stderr, exitCode,
                    Duration.between(started, collectedAt).toMillis(), collectedAt, failureCode,
                    evidence, rawOut.truncated() || rawErr.truncated(), redacted, evidenceHash, capabilities.hostId());
        } catch (IOException exception) {
            return failure(request.toolName(), "restricted process could not start", started,
                    ToolExecutionFailureCode.PROCESS_START_FAILED, capabilities.hostId());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return failure(request.toolName(), "restricted operation was interrupted", started,
                    ToolExecutionFailureCode.COMMAND_INTERRUPTED, capabilities.hostId());
        } finally {
            if (process != null && process.isAlive()) {
                terminateTree(process);
            }
        }
    }

    private boolean safeExecutable(String executable) {
        if (executable == null || !executable.matches("^/[A-Za-z0-9._/-]{1,255}$")
                || executable.contains("//") || executable.contains("/../") || executable.endsWith("/..")) {
            return false;
        }
        String name = executable.substring(executable.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return !name.isBlank() && !DENIED_EXECUTABLES.contains(name);
    }

    private List<String> structuredRecords(RestrictedExecutionRequest request, String stdout) {
        List<String> lines = stdout.lines().limit(500).toList();
        if ((request.operationId() == RestrictedOperationId.PROCESS_PORT_OWNER
                || request.operationId() == RestrictedOperationId.NETWORK_SOCKET_OWNER)
                && request.arguments().get("port") instanceof Number port) {
            String marker = ":" + port.intValue();
            return lines.stream().filter(line -> line.contains(marker)).toList();
        }
        return lines;
    }

    private Map<String, Object> evidence(
            RestrictedExecutionRequest request,
            String hostId,
            List<String> records,
            Instant collectedAt,
            boolean truncated,
            boolean redacted,
            String evidenceHash
    ) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", request.operationId().name());
        data.put("records", records);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("collectedAt", collectedAt.toString());
        result.put("hostId", hostId);
        result.put("toolName", request.toolName());
        result.put("truncated", truncated);
        result.put("redacted", redacted);
        result.put("evidenceHash", evidenceHash);
        result.put("data", Map.copyOf(data));
        return Map.copyOf(result);
    }

    private String evidenceHash(
            RestrictedExecutionRequest request,
            String hostId,
            List<String> records,
            Instant collectedAt
    ) {
        String canonical = request.toolName() + "|" + request.operationId().name() + "|" + hostId + "|"
                + collectedAt + "|" + String.join("\n", records);
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private ToolExecutionResult failure(
            String toolName,
            String reason,
            Instant started,
            ToolExecutionFailureCode code,
            String hostId
    ) {
        Instant now = clock.instant();
        return new ToolExecutionResult(toolName, false, "", reason, null,
                Math.max(0, Duration.between(started, now).toMillis()), now, code,
                Map.of(), false, false, "", hostId);
    }

    private BoundedOutput readLimited(InputStream input, int limit) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[1024];
            boolean truncated = false;
            while (true) {
                int read = input.read(chunk);
                if (read < 0) {
                    break;
                }
                int accepted = Math.min(read, Math.max(0, limit - buffer.size()));
                if (accepted > 0) {
                    buffer.write(chunk, 0, accepted);
                }
                if (accepted < read || buffer.size() >= limit) {
                    truncated = true;
                    break;
                }
            }
            return new BoundedOutput(buffer.toString(StandardCharsets.UTF_8), truncated);
        } catch (IOException exception) {
            return new BoundedOutput("", false);
        }
    }

    private boolean permissionDenied(String stderr) {
        String normalized = stderr.toLowerCase(Locale.ROOT);
        return normalized.contains("permission denied") || normalized.contains("operation not permitted");
    }

    private void terminateTree(Process process) {
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (RuntimeException ignored) {
            // Continue with the main process.
        }
        process.destroyForcibly();
    }

    private record BoundedOutput(String text, boolean truncated) {
    }
}

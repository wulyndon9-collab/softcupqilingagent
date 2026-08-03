package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.executor.ProcessLauncher;
import com.cup.opsagent.os.CapabilityProbe;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.os.ProbeResult;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolExecutionFailureCode;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class LocalRestrictedExecutorTest {

    private static final Instant NOW = Instant.parse("2026-07-14T00:00:00Z");

    @Test
    void returnsCapabilityUnavailableWithoutLaunchingAProcess() {
        AtomicInteger launches = new AtomicInteger();
        OperatingSystemCapabilityDetector detector = detector(false);
        LocalRestrictedExecutor executor = executor(detector, command -> {
            launches.incrementAndGet();
            return new FakeProcess(true, 0, "", "");
        });

        ToolExecutionResult result = executor.execute(request(
                detector, RestrictedOperationId.RESOURCE_MEMORY, Map.of(), 1_024, 100));

        assertThat(result.failureCode()).isEqualTo(ToolExecutionFailureCode.CAPABILITY_UNAVAILABLE);
        assertThat(launches).hasValue(0);
    }

    @Test
    void refusesPrivilegedOperationsInTheLocalExecutorEvenWithAClaimedCapability() {
        OperatingSystemCapabilityDetector detector = detector(true);
        Map<String, Object> arguments = Map.of("serviceName", "nginx");
        RestrictedExecutionRequest request = new RestrictedExecutionRequest(
                RestrictedOperationId.SERVICE_RESTART, "restart_service", "1.0.0", arguments,
                RiskLevel.MEDIUM, ActionHasher.hash("restart_service", arguments, RiskLevel.MEDIUM),
                detector.capabilities().hostId(), "execution-1", NOW.plusSeconds(60),
                "server-only-capability", 100, 1_024);

        ToolExecutionResult result = executor(detector,
                command -> new FakeProcess(true, 0, "", "")).execute(request);

        assertThat(result.failureCode()).isEqualTo(ToolExecutionFailureCode.PERMISSION_DENIED);
        assertThat(result.stderr()).contains("refuses privileged");
    }

    @Test
    void enforcesTimeoutAndTerminatesTheProcessTree() {
        OperatingSystemCapabilityDetector detector = detector(true);
        FakeProcess process = new FakeProcess(false, 0, "partial", "");

        ToolExecutionResult result = executor(detector, command -> process).execute(request(
                detector, RestrictedOperationId.RESOURCE_LOAD, Map.of(), 1_024, 10));

        assertThat(result.failureCode()).as(result.stderr()).isEqualTo(ToolExecutionFailureCode.COMMAND_TIMEOUT);
        assertThat(process.destroyed).isTrue();
    }

    @Test
    void truncatesAndHashesBoundedOutput() {
        OperatingSystemCapabilityDetector detector = detector(true);
        FakeProcess process = new FakeProcess(true, 0, "0123456789abcdef", "");

        ToolExecutionResult result = executor(detector, command -> process).execute(request(
                detector, RestrictedOperationId.RESOURCE_LOAD, Map.of(), 8, 100));

        assertThat(result.success()).as(result.stderr()).isTrue();
        assertThat(result.truncated()).isTrue();
        assertThat(result.stdout().getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(8);
        assertThat(result.evidenceHash()).matches("^[a-f0-9]{64}$");
        assertThat(result.structuredOutput()).containsEntry("truncated", true);
    }

    @Test
    void classifiesPermissionAndParseFailuresWithoutLeakingAnException() {
        OperatingSystemCapabilityDetector detector = detector(true);
        ToolExecutionResult permission = executor(detector,
                command -> new FakeProcess(true, 1, "", "permission denied")).execute(request(
                detector, RestrictedOperationId.RESOURCE_LOAD, Map.of(), 1_024, 100));
        ToolExecutionResult parse = executor(detector,
                command -> new FakeProcess(true, 2, "bad", "unexpected output")).execute(request(
                detector, RestrictedOperationId.RESOURCE_LOAD, Map.of(), 1_024, 100));

        assertThat(permission.failureCode()).as(permission.stderr()).isEqualTo(ToolExecutionFailureCode.PERMISSION_DENIED);
        assertThat(parse.failureCode()).as(parse.stderr()).isEqualTo(ToolExecutionFailureCode.OUTPUT_PARSE_FAILED);
    }

    private LocalRestrictedExecutor executor(OperatingSystemCapabilityDetector detector, ProcessLauncher launcher) {
        return new LocalRestrictedExecutor(detector, new RestrictedOperationCatalog(),
                Clock.fixed(NOW, ZoneOffset.UTC), launcher);
    }

    private RestrictedExecutionRequest request(
            OperatingSystemCapabilityDetector detector,
            RestrictedOperationId operation,
            Map<String, Object> arguments,
            int outputLimit,
            long timeoutMs
    ) {
        return RestrictedExecutionRequest.readOnly(operation, "inspect_resources", "1.0.0", arguments,
                detector.capabilities().hostId(), "execution-1", NOW.plusSeconds(60),
                timeoutMs, outputLimit);
    }

    private OperatingSystemCapabilityDetector detector(boolean freeAvailable) {
        return new OperatingSystemCapabilityDetector(new FixtureProbe(freeAvailable),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static final class FixtureProbe implements CapabilityProbe {
        private final Set<Path> commands;

        private FixtureProbe(boolean freeAvailable) {
            java.util.HashSet<Path> paths = new java.util.HashSet<>(Set.of(
                    Path.of("/usr/bin/ps"), Path.of("/usr/bin/systemctl"), Path.of("/usr/bin/df"),
                    Path.of("/usr/bin/uptime"), Path.of("/usr/sbin/ss"), Path.of("/usr/sbin/ip"),
                    Path.of("/usr/bin/journalctl"), Path.of("/usr/bin/resolvectl"),
                    Path.of("/usr/bin/lsof"), Path.of("/usr/sbin/service")));
            if (freeAvailable) {
                paths.add(Path.of("/usr/bin/free"));
            }
            commands = Set.copyOf(paths);
        }

        public String osName() { return "Linux"; }
        public String currentAccount() { return "safeops"; }
        public String hostName() { return "fixture-host"; }
        public boolean exists(Path path) { return path.equals(Path.of("/run/systemd/system"))
                || path.equals(Path.of("/proc/self/status")); }
        public boolean executable(Path path) { return commands.contains(path); }
        public String readFixedFile(Path path, int maxBytes) { return "ID=kylin\nVERSION_ID=V10\n"; }
        public ProbeResult runVersion(List<String> argv, Duration timeout, int maxBytes) {
            return new ProbeResult(true, "fixture 1.0");
        }
    }

    private static final class FakeProcess extends Process {
        private final boolean completes;
        private final int exitCode;
        private final ByteArrayInputStream stdout;
        private final ByteArrayInputStream stderr;
        private volatile boolean destroyed;

        private FakeProcess(boolean completes, int exitCode, String stdout, String stderr) {
            this.completes = completes;
            this.exitCode = exitCode;
            this.stdout = new ByteArrayInputStream(stdout.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            this.stderr = new ByteArrayInputStream(stderr.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        public java.io.OutputStream getOutputStream() { return java.io.OutputStream.nullOutputStream(); }
        public java.io.InputStream getInputStream() { return stdout; }
        public java.io.InputStream getErrorStream() { return stderr; }
        public int waitFor() { return exitCode; }
        public boolean waitFor(long timeout, TimeUnit unit) { return completes; }
        public int exitValue() { return exitCode; }
        public void destroy() { destroyed = true; }
        public Process destroyForcibly() { destroyed = true; return this; }
        public boolean isAlive() { return !completes && !destroyed; }
    }
}

package com.cup.opsagent.tool.os;

import com.cup.opsagent.executor.restricted.RestrictedExecutionRequest;
import com.cup.opsagent.executor.restricted.RestrictedExecutor;
import com.cup.opsagent.executor.restricted.RestrictedOperationId;
import com.cup.opsagent.os.CapabilityProbe;
import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import com.cup.opsagent.os.ProbeResult;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OsInspectionToolsTest {

    private final RecordingExecutor executor = new RecordingExecutor();
    private final OperatingSystemCapabilityDetector detector = new OperatingSystemCapabilityDetector(
            new FixtureProbe(), Clock.fixed(Instant.parse("2026-07-14T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void exposesEightGovernedReadOnlyPluginCategoriesWithClosedSchemas() {
        List<OpsTool> tools = List.of(
                new ProcessInspectionTool(executor, detector),
                new NetworkInspectionTool(executor, detector),
                new LogInspectionTool(executor, detector),
                new ServiceInspectionTool(executor, detector),
                new ResourceInspectionTool(executor, detector),
                new FilesystemInspectionTool(executor, detector),
                new ContainerInspectionTool(executor, detector),
                new SecurityInspectionTool(executor, detector));

        assertThat(tools).extracting(tool -> tool.definition().name()).containsExactly(
                "inspect_process", "inspect_network", "inspect_logs", "inspect_services", "inspect_resources",
                "inspect_filesystem", "inspect_containers", "inspect_security");
        assertThat(tools).allSatisfy(tool -> {
            assertThat(tool.definition().readOnly()).isTrue();
            assertThat(tool.definition().destructive()).isFalse();
            assertThat(tool.definition().mcpExposed()).isTrue();
            assertThat(tool.definition().inputSchema().get("additionalProperties")).isEqualTo(false);
            assertThat(tool.definition().supportedOperatingSystems()).containsExactly("linux");
            assertThat(tool.definition().verifier()).isEqualTo("ReadOnlyToolVerifier");
        });
    }

    @Test
    void mapsEachCategoryToARegisteredRestrictedOperation() {
        assertOperation(new ProcessInspectionTool(executor, detector), Map.of("operation", "LIST"),
                RestrictedOperationId.PROCESS_LIST);
        assertOperation(new NetworkInspectionTool(executor, detector), Map.of("operation", "CONNECTIONS"),
                RestrictedOperationId.NETWORK_CONNECTIONS);
        assertOperation(new LogInspectionTool(executor, detector), Map.of("operation", "SYSTEM_ERRORS"),
                RestrictedOperationId.LOG_SYSTEM_ERRORS);
        assertOperation(new ServiceInspectionTool(executor, detector), Map.of("operation", "FAILED"),
                RestrictedOperationId.SERVICE_FAILED);
        assertOperation(new ResourceInspectionTool(executor, detector), Map.of("operation", "MEMORY"),
                RestrictedOperationId.RESOURCE_MEMORY);
        assertOperation(new FilesystemInspectionTool(executor, detector),
                Map.of("operation", "FILESYSTEMS"), RestrictedOperationId.FILESYSTEM_USAGE);
        assertOperation(new FilesystemInspectionTool(executor, detector),
                Map.of("operation", "INODES"), RestrictedOperationId.FILESYSTEM_INODES);
        assertOperation(new FilesystemInspectionTool(executor, detector),
                Map.of("operation", "MOUNTS"), RestrictedOperationId.FILESYSTEM_MOUNTS);
        assertOperation(new FilesystemInspectionTool(executor, detector),
                Map.of("operation", "DIRECTORY_USAGE", "scope", "VAR"),
                RestrictedOperationId.FILESYSTEM_DIRECTORY_USAGE);
        assertOperation(new ContainerInspectionTool(executor, detector), Map.of("operation", "LIST"),
                RestrictedOperationId.CONTAINER_LIST);
        assertOperation(new ContainerInspectionTool(executor, detector), Map.of("operation", "HEALTH"),
                RestrictedOperationId.CONTAINER_HEALTH);
        assertOperation(new ContainerInspectionTool(executor, detector), Map.of("operation", "RESOURCES"),
                RestrictedOperationId.CONTAINER_RESOURCES);
        assertOperation(new ContainerInspectionTool(executor, detector), Map.of("operation", "IMAGES"),
                RestrictedOperationId.CONTAINER_IMAGES);
        assertOperation(new SecurityInspectionTool(executor, detector),
                Map.of("operation", "LOGIN_FAILURES", "minutes", 30, "lines", 50),
                RestrictedOperationId.SECURITY_LOGIN_FAILURES);
        assertOperation(new SecurityInspectionTool(executor, detector),
                Map.of("operation", "SUDO_ACTIVITY", "minutes", 30, "lines", 50),
                RestrictedOperationId.SECURITY_SUDO_ACTIVITY);
        assertOperation(new SecurityInspectionTool(executor, detector), Map.of("operation", "FIREWALL"),
                RestrictedOperationId.SECURITY_FIREWALL);
        assertOperation(new SecurityInspectionTool(executor, detector), Map.of("operation", "MAC_STATUS"),
                RestrictedOperationId.SECURITY_MAC_STATUS);
    }

    private void assertOperation(OpsTool tool, Map<String, Object> arguments, RestrictedOperationId expected) {
        ToolExecutionResult result = tool.execute(new ToolCall(
                tool.definition().name(), arguments, "trace-1", "context-1", "actor-a",
                "", "", tool.definition().version(), "", null, ""));
        assertThat(result.success()).isTrue();
        assertThat(executor.last.operationId()).isEqualTo(expected);
        assertThat(executor.last.arguments()).doesNotContainKey("operation");
    }

    private static final class RecordingExecutor implements RestrictedExecutor {
        private RestrictedExecutionRequest last;

        @Override
        public ToolExecutionResult execute(RestrictedExecutionRequest request) {
            last = request;
            Instant now = Instant.parse("2026-07-14T00:00:00Z");
            String hash = "a".repeat(64);
            Map<String, Object> output = Map.of(
                    "collectedAt", now.toString(), "hostId", request.hostId(), "toolName", request.toolName(),
                    "truncated", false, "redacted", false, "evidenceHash", hash, "data", Map.of());
            return new ToolExecutionResult(request.toolName(), true, "fixture", "", 0, 1, now,
                    null, output, false, false, hash, request.hostId());
        }

        @Override
        public String executorType() {
            return "fixture";
        }
    }

    private static final class FixtureProbe implements CapabilityProbe {
        private final Set<Path> commands = Set.of(
                Path.of("/usr/bin/ps"), Path.of("/usr/bin/systemctl"), Path.of("/usr/bin/df"),
                Path.of("/usr/bin/free"), Path.of("/usr/bin/uptime"), Path.of("/usr/sbin/ss"),
                Path.of("/usr/sbin/ip"), Path.of("/usr/bin/journalctl"), Path.of("/usr/bin/resolvectl"),
                Path.of("/usr/bin/lsof"), Path.of("/usr/sbin/service"));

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
}

package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.os.CommandCapability;
import com.cup.opsagent.os.OperatingSystemCapabilities;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestrictedOperationCatalogTest {

    private final RestrictedOperationCatalog catalog = new RestrictedOperationCatalog();
    private final OperatingSystemCapabilities capabilities = capabilities();

    @Test
    void shouldBuildOnlyFixedArgvWithoutShell() {
        RestrictedCommandPlan plan = catalog.build(
                RestrictedOperationId.LOG_SERVICE,
                Map.of("serviceName", "nginx", "minutes", 5, "lines", 20), capabilities);

        assertThat(plan.argv()).containsExactly(
                "/usr/bin/journalctl", "--no-pager", "--output=short-iso", "--since=-5min",
                "--lines=20", "--unit", "nginx");
        assertThat(plan.argv().getFirst()).startsWith("/");
        assertThat(plan.argv()).doesNotContain("sh", "bash", "-c");
        assertThat(plan.privileged()).isFalse();
    }

    @Test
    void shouldRejectArgumentInjectionAndUnexpectedFields() {
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.SERVICE_STATUS,
                Map.of("serviceName", "nginx;rm"), capabilities)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.NETWORK_INTERFACES,
                Map.of("interfaceName", "eth0;id"), capabilities)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.PROCESS_LIST,
                Map.of("command", "id"), capabilities)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldMarkOnlyRestartAsPrivileged() {
        RestrictedCommandPlan restart = catalog.build(
                RestrictedOperationId.SERVICE_RESTART, Map.of("serviceName", "nginx"), capabilities);

        assertThat(restart.argv()).containsExactly("/usr/bin/systemctl", "restart", "--", "nginx");
        assertThat(restart.privileged()).isTrue();
        assertThat(catalog.privileged(RestrictedOperationId.SERVICE_RESTART)).isTrue();
        assertThat(catalog.privileged(RestrictedOperationId.SERVICE_STATUS)).isFalse();
    }

    @Test
    void shouldBuildNewInspectionOperationsAsFixedReadOnlyArgv() {
        RestrictedCommandPlan filesystem = catalog.build(
                RestrictedOperationId.FILESYSTEM_DIRECTORY_USAGE, Map.of("scope", "VAR"), capabilities);
        RestrictedCommandPlan containers = catalog.build(
                RestrictedOperationId.CONTAINER_RESOURCES, Map.of(), capabilities);
        RestrictedCommandPlan security = catalog.build(
                RestrictedOperationId.SECURITY_FIREWALL, Map.of(), capabilities);

        assertThat(filesystem.argv()).containsExactly(
                "/usr/bin/du", "-x", "-B1", "--max-depth=1", "--", "/var");
        assertThat(containers.argv()).containsExactly(
                "/usr/bin/docker", "stats", "--no-stream", "--all");
        assertThat(security.argv()).containsExactly("/usr/bin/firewall-cmd", "--list-all");
        assertThat(List.of(filesystem, containers, security)).allSatisfy(plan -> {
            assertThat(plan.privileged()).isFalse();
            assertThat(plan.argv()).doesNotContain("sh", "bash", "-c", "sudo");
            assertThat(plan.argv().getFirst()).startsWith("/");
        });
    }

    @Test
    void shouldRejectNewToolArgumentInjectionAndUnboundedScopes() {
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.FILESYSTEM_DIRECTORY_USAGE,
                Map.of("scope", "../../etc"), capabilities)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.CONTAINER_LIST,
                Map.of("command", "exec"), capabilities)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.build(RestrictedOperationId.SECURITY_FIREWALL,
                Map.of("path", "/etc"), capabilities)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldUseReviewedContainerFirewallAndMacFallbacks() {
        Map<String, CommandCapability> commands = new java.util.HashMap<>(capabilities.commands());
        commands.remove("docker");
        commands.remove("firewall-cmd");
        commands.remove("getenforce");
        commands.put("podman", new CommandCapability("podman", "/usr/bin/podman", "1", true));
        commands.put("nft", new CommandCapability("nft", "/usr/sbin/nft", "1", true));
        commands.put("apparmor_status", new CommandCapability(
                "apparmor_status", "/usr/sbin/apparmor_status", "1", true));
        OperatingSystemCapabilities fallback = new OperatingSystemCapabilities(
                capabilities.osFamily(), capabilities.distribution(), capabilities.version(),
                capabilities.systemd(), capabilities.procFilesystem(), commands,
                capabilities.currentAccount(), capabilities.privileged(), capabilities.hostId(),
                capabilities.detectedAt());

        assertThat(catalog.build(RestrictedOperationId.CONTAINER_LIST, Map.of(), fallback).argv().getFirst())
                .isEqualTo("/usr/bin/podman");
        assertThat(catalog.build(RestrictedOperationId.SECURITY_FIREWALL, Map.of(), fallback).argv())
                .containsExactly("/usr/sbin/nft", "--numeric", "list", "ruleset");
        assertThat(catalog.build(RestrictedOperationId.SECURITY_MAC_STATUS, Map.of(), fallback).argv())
                .containsExactly("/usr/sbin/apparmor_status");
    }

    private OperatingSystemCapabilities capabilities() {
        Map<String, CommandCapability> commands = Map.ofEntries(
                entry("ps", "/usr/bin/ps"), entry("lsof", "/usr/bin/lsof"),
                entry("ss", "/usr/sbin/ss"), entry("ip", "/usr/sbin/ip"),
                entry("journalctl", "/usr/bin/journalctl"), entry("systemctl", "/usr/bin/systemctl"),
                entry("service", "/usr/sbin/service"), entry("df", "/usr/bin/df"),
                entry("free", "/usr/bin/free"), entry("uptime", "/usr/bin/uptime"),
                entry("resolvectl", "/usr/bin/resolvectl"), entry("findmnt", "/usr/bin/findmnt"),
                entry("du", "/usr/bin/du"), entry("docker", "/usr/bin/docker"),
                entry("firewall-cmd", "/usr/bin/firewall-cmd"), entry("getenforce", "/usr/bin/getenforce"));
        return new OperatingSystemCapabilities("linux", "kylin", "V10", true, true,
                commands, "safeops", false, "host-0123456789abcdef01234567", Instant.EPOCH);
    }

    private Map.Entry<String, CommandCapability> entry(String name, String path) {
        return Map.entry(name, new CommandCapability(name, path, "1", true));
    }
}

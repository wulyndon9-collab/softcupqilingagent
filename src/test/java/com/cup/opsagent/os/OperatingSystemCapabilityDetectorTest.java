package com.cup.opsagent.os;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OperatingSystemCapabilityDetectorTest {

    @Test
    void shouldDetectFromFixtureWithoutScanningTheHost() {
        FixtureProbe probe = new FixtureProbe();
        OperatingSystemCapabilityDetector detector = new OperatingSystemCapabilityDetector(
                probe, Clock.fixed(Instant.parse("2026-07-14T00:00:00Z"), ZoneOffset.UTC));

        OperatingSystemCapabilities result = detector.capabilities();

        assertThat(result.osFamily()).isEqualTo("linux");
        assertThat(result.distribution()).isEqualTo("kylin");
        assertThat(result.version()).isEqualTo("V10");
        assertThat(result.systemd()).isTrue();
        assertThat(result.procFilesystem()).isTrue();
        assertThat(result.privileged()).isFalse();
        assertThat(result.command("ps")).isPresent();
        assertThat(result.command("findmnt")).isPresent();
        assertThat(result.command("docker")).isPresent();
        assertThat(result.command("firewall-cmd")).isPresent();
        assertThat(result.command("lsof")).isEmpty();
        assertThat(result.hostId()).matches("host-[a-f0-9]{24}");
        assertThat(probe.versionArgv).allSatisfy(argv -> {
            assertThat(argv.getFirst()).startsWith("/");
            assertThat(argv).hasSizeBetween(1, 2);
        });
        assertThat(detector.capabilities()).isSameAs(result);
    }

    private static final class FixtureProbe implements CapabilityProbe {
        private final Set<Path> executable = Set.of(
                Path.of("/usr/bin/ps"), Path.of("/usr/bin/systemctl"), Path.of("/usr/bin/df"),
                Path.of("/usr/bin/free"), Path.of("/usr/bin/uptime"), Path.of("/usr/sbin/ss"),
                Path.of("/usr/sbin/ip"), Path.of("/usr/bin/journalctl"), Path.of("/usr/bin/resolvectl"),
                Path.of("/usr/bin/findmnt"), Path.of("/usr/bin/du"), Path.of("/usr/bin/docker"),
                Path.of("/usr/bin/firewall-cmd"), Path.of("/usr/sbin/getenforce"));
        private final List<List<String>> versionArgv = new ArrayList<>();

        public String osName() { return "Linux"; }
        public String currentAccount() { return "safeops"; }
        public String hostName() { return "fixture-host"; }
        public boolean exists(Path path) {
            return path.equals(Path.of("/run/systemd/system")) || path.equals(Path.of("/proc/self/status"));
        }
        public boolean executable(Path path) { return executable.contains(path); }
        public String readFixedFile(Path path, int maxBytes) { return "ID=kylin\nVERSION_ID=V10\n"; }
        public ProbeResult runVersion(List<String> argv, Duration timeout, int maxBytes) {
            versionArgv.add(List.copyOf(argv));
            return new ProbeResult(true, argv.getFirst() + " version 1\nignored");
        }
    }
}

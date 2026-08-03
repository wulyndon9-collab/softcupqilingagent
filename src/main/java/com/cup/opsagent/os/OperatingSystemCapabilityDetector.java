package com.cup.opsagent.os;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class OperatingSystemCapabilityDetector {

    private static final Map<String, List<String>> CANDIDATES = Map.ofEntries(
            Map.entry("lsof", List.of("/usr/bin/lsof", "/usr/sbin/lsof")),
            Map.entry("ss", List.of("/usr/sbin/ss", "/usr/bin/ss", "/bin/ss")),
            Map.entry("netstat", List.of("/usr/bin/netstat", "/bin/netstat")),
            Map.entry("journalctl", List.of("/usr/bin/journalctl", "/bin/journalctl")),
            Map.entry("systemctl", List.of("/usr/bin/systemctl", "/bin/systemctl")),
            Map.entry("service", List.of("/usr/sbin/service", "/usr/bin/service")),
            Map.entry("ps", List.of("/usr/bin/ps", "/bin/ps")),
            Map.entry("ip", List.of("/usr/sbin/ip", "/usr/bin/ip", "/bin/ip")),
            Map.entry("df", List.of("/usr/bin/df", "/bin/df")),
            Map.entry("free", List.of("/usr/bin/free", "/bin/free")),
            Map.entry("uptime", List.of("/usr/bin/uptime", "/bin/uptime")),
            Map.entry("resolvectl", List.of("/usr/bin/resolvectl", "/bin/resolvectl")),
            Map.entry("findmnt", List.of("/usr/bin/findmnt", "/bin/findmnt")),
            Map.entry("du", List.of("/usr/bin/du", "/bin/du")),
            Map.entry("docker", List.of("/usr/bin/docker", "/usr/local/bin/docker")),
            Map.entry("podman", List.of("/usr/bin/podman", "/usr/local/bin/podman")),
            Map.entry("firewall-cmd", List.of("/usr/bin/firewall-cmd", "/bin/firewall-cmd")),
            Map.entry("nft", List.of("/usr/sbin/nft", "/usr/bin/nft")),
            Map.entry("getenforce", List.of("/usr/sbin/getenforce", "/usr/bin/getenforce")),
            Map.entry("apparmor_status", List.of("/usr/sbin/apparmor_status", "/usr/bin/apparmor_status"))
    );

    private final CapabilityProbe probe;
    private final Clock clock;
    private volatile OperatingSystemCapabilities cached;

    @Autowired
    public OperatingSystemCapabilityDetector() {
        this(new JvmCapabilityProbe(), Clock.systemUTC());
    }

    public OperatingSystemCapabilityDetector(CapabilityProbe probe, Clock clock) {
        this.probe = probe;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public OperatingSystemCapabilities capabilities() {
        OperatingSystemCapabilities current = cached;
        if (current == null) {
            synchronized (this) {
                current = cached;
                if (current == null) {
                    current = detect();
                    cached = current;
                }
            }
        }
        return current;
    }

    public synchronized OperatingSystemCapabilities refresh() {
        cached = detect();
        return cached;
    }

    private OperatingSystemCapabilities detect() {
        String osName = safe(probe.osName());
        boolean linux = osName.toLowerCase(Locale.ROOT).contains("linux");
        Map<String, String> release = linux ? parseOsRelease(probe.readFixedFile(Path.of("/etc/os-release"), 8192)) : Map.of();
        Map<String, CommandCapability> commands = new LinkedHashMap<>();
        CANDIDATES.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                commands.put(entry.getKey(), detectCommand(entry.getKey(), entry.getValue())));
        boolean systemd = linux
                && probe.exists(Path.of("/run/systemd/system"))
                && commands.get("systemctl").available();
        boolean proc = linux && probe.exists(Path.of("/proc/self/status"));
        String account = bounded(safe(probe.currentAccount()), 128);
        return new OperatingSystemCapabilities(
                linux ? "linux" : normalizedFamily(osName),
                bounded(release.getOrDefault("ID", osName), 128),
                bounded(release.getOrDefault("VERSION_ID", System.getProperty("os.version", "unknown")), 128),
                systemd,
                proc,
                commands,
                account,
                "root".equals(account),
                hostId(probe.hostName(), osName),
                clock.instant()
        );
    }

    private CommandCapability detectCommand(String name, List<String> candidates) {
        for (String candidate : candidates) {
            Path path = Path.of(candidate);
            if (probe.executable(path)) {
                ProbeResult result = probe.runVersion(versionCommand(name, candidate), Duration.ofSeconds(1), 1024);
                return new CommandCapability(name, candidate, firstLine(result.output()), true);
            }
        }
        return CommandCapability.unavailable(name);
    }

    private List<String> versionCommand(String name, String path) {
        return switch (name) {
            case "lsof" -> List.of(path, "-v");
            case "ip" -> List.of(path, "-Version");
            case "getenforce" -> List.of(path);
            default -> List.of(path, "--version");
        };
    }

    private Map<String, String> parseOsRelease(String content) {
        Map<String, String> result = new LinkedHashMap<>();
        if (content == null) {
            return result;
        }
        content.lines().limit(128).forEach(line -> {
            int separator = line.indexOf('=');
            if (separator > 0) {
                String key = line.substring(0, separator).trim();
                String value = line.substring(separator + 1).trim().replaceAll("^[\\\"]|[\\\"]$", "");
                if (("ID".equals(key) || "VERSION_ID".equals(key)) && value.matches("^[A-Za-z0-9._-]{1,128}$")) {
                    result.put(key, value);
                }
            }
        });
        return Map.copyOf(result);
    }

    private String hostId(String hostName, String osName) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((safe(hostName) + "|" + safe(osName)).getBytes(StandardCharsets.UTF_8));
            return "host-" + java.util.HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private String firstLine(String value) {
        return bounded(value == null ? "" : value.lines().findFirst().orElse(""), 256);
    }

    private String normalizedFamily(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-");
        return bounded(normalized.isBlank() ? "unknown" : normalized, 64);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String bounded(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}

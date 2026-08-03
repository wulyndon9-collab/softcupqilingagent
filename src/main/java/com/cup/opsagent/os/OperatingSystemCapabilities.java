package com.cup.opsagent.os;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public record OperatingSystemCapabilities(
        String osFamily,
        String distribution,
        String version,
        boolean systemd,
        boolean procFilesystem,
        Map<String, CommandCapability> commands,
        String currentAccount,
        boolean privileged,
        String hostId,
        Instant detectedAt
) {
    public OperatingSystemCapabilities {
        commands = commands == null ? Map.of() : Map.copyOf(commands);
    }

    public Optional<CommandCapability> command(String name) {
        CommandCapability capability = commands.get(name);
        return capability != null && capability.available() ? Optional.of(capability) : Optional.empty();
    }
}

package com.cup.opsagent.executor;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProcessBuilderProcessLauncherTest {

    @Test
    void shouldRetainOnlyTheStrictEnvironmentNeededByFixedCommands() {
        Map<String, String> safe = ProcessBuilderProcessLauncher.sanitizedEnvironment(Map.of(
                "PATH", "/usr/local/bin:/usr/bin:/bin",
                "XDG_RUNTIME_DIR", "/run/user/1000",
                "DBUS_SESSION_BUS_ADDRESS", "unix:path=/run/user/1000/bus",
                "API_TOKEN", "must-not-leak",
                "HTTP_PROXY", "http://untrusted.example"
        ));

        assertThat(safe).containsEntry("PATH", "/usr/local/bin:/usr/bin:/bin")
                .containsEntry("XDG_RUNTIME_DIR", "/run/user/1000")
                .containsEntry("LANG", "C.UTF-8")
                .containsEntry("LC_ALL", "C.UTF-8")
                .doesNotContainKeys("DBUS_SESSION_BUS_ADDRESS", "API_TOKEN", "HTTP_PROXY");
    }

    @Test
    void shouldRejectUnsafeRuntimeDirectoryAndOversizedPath() {
        Map<String, String> safe = ProcessBuilderProcessLauncher.sanitizedEnvironment(Map.of(
                "PATH", "x".repeat(4097),
                "XDG_RUNTIME_DIR", "/run/user/1000/../../tmp/attacker"
        ));

        assertThat(safe).containsOnly(
                Map.entry("LANG", "C.UTF-8"),
                Map.entry("LC_ALL", "C.UTF-8")
        );
    }
}

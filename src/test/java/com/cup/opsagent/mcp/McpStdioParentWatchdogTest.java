package com.cup.opsagent.mcp;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class McpStdioParentWatchdogTest {

    @Test
    void terminatesWhenOriginalStdioLauncherDisappears() throws Exception {
        McpProperties properties = new McpProperties();
        properties.setStdioParentWatchEnabled(true);
        properties.setStdioParentCheckInterval(Duration.ofMillis(10));
        AtomicBoolean parentAttached = new AtomicBoolean(true);
        CountDownLatch terminated = new CountDownLatch(1);
        McpStdioParentWatchdog watchdog = new McpStdioParentWatchdog(
                properties, parentAttached::get, terminated::countDown);

        try {
            watchdog.start();
            assertThat(watchdog.isRunning()).isTrue();
            parentAttached.set(false);

            assertThat(terminated.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(watchdog.isRunning()).isFalse();
        } finally {
            watchdog.stop();
        }
    }

    @Test
    void remainsDisabledOutsideConfiguredStdioLifecycle() {
        McpProperties properties = new McpProperties();
        AtomicBoolean terminated = new AtomicBoolean();
        McpStdioParentWatchdog watchdog = new McpStdioParentWatchdog(
                properties, () -> false, () -> terminated.set(true));

        watchdog.start();

        assertThat(watchdog.isRunning()).isFalse();
        assertThat(terminated).isFalse();
    }
}

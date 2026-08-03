package com.cup.opsagent.mcp;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

@Component
@Profile("mcp-stdio")
final class McpStdioParentWatchdog implements SmartLifecycle {

    private final boolean enabled;
    private final Duration checkInterval;
    private final BooleanSupplier parentAttached;
    private final Runnable terminateProcess;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Thread watcher;

    @Autowired
    McpStdioParentWatchdog(McpProperties properties) {
        this(properties, attachedToOriginalParent(), () -> System.exit(0));
    }

    McpStdioParentWatchdog(
            McpProperties properties,
            BooleanSupplier parentAttached,
            Runnable terminateProcess
    ) {
        this.enabled = properties.isStdioParentWatchEnabled();
        this.checkInterval = properties.getStdioParentCheckInterval();
        this.parentAttached = parentAttached;
        this.terminateProcess = terminateProcess;
    }

    @Override
    public void start() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        watcher = Thread.ofPlatform().daemon(true).name("mcp-stdio-parent-watchdog").start(this::watch);
    }

    @Override
    public void stop() {
        running.set(false);
        Thread active = watcher;
        if (active != null) {
            active.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void watch() {
        while (running.get()) {
            try {
                Thread.sleep(checkInterval);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
            if (running.get() && !parentAttached.getAsBoolean()) {
                running.set(false);
                terminateProcess.run();
                return;
            }
        }
    }

    private static BooleanSupplier attachedToOriginalParent() {
        long originalParentPid = ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(-1L);
        if (originalParentPid <= 1L) {
            // A stdio server that finishes booting only after its SSH launcher has
            // already disappeared can be re-parented to init before this bean starts.
            return () -> false;
        }
        return () -> ProcessHandle.current().parent()
                .filter(parent -> parent.pid() == originalParentPid && parent.isAlive())
                .isPresent();
    }
}

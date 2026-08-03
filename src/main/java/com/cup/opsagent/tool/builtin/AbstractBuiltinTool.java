package com.cup.opsagent.tool.builtin;

import com.cup.opsagent.executor.CommandExecutionOptions;
import com.cup.opsagent.executor.CommandRunner;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.RollbackCapability;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.cup.opsagent.tool.core.ToolSchemas;
import com.cup.opsagent.tool.core.OutputSensitivity;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

abstract class AbstractBuiltinTool {

    protected static final long DEFAULT_TIMEOUT_MS = 5000;
    protected static final int DEFAULT_OUTPUT_LIMIT_BYTES = 20_000;

    protected final CommandRunner commandRunner;

    protected AbstractBuiltinTool(CommandRunner commandRunner) {
        this.commandRunner = Objects.requireNonNull(commandRunner, "commandRunner must not be null");
    }

    protected ToolDefinition readOnlyDefinition(String name, String description, Map<String, String> inputSchema) {
        return new ToolDefinition(
                name,
                "1.0.0",
                name,
                description,
                ToolSchemas.fromLegacy(inputSchema),
                ToolSchemas.evidenceOutputSchema(),
                RiskLevel.LOW,
                Set.of(PermissionRequirement.READ_ONLY_OS),
                true,
                false,
                false,
                ToolIdempotency.SAFE_RETRY,
                Set.of("linux"),
                DEFAULT_TIMEOUT_MS,
                DEFAULT_OUTPUT_LIMIT_BYTES,
                "ReadOnlyToolVerifier",
                RollbackCapability.NONE,
                false,
                true,
                OutputSensitivity.INTERNAL
        );
    }

    protected CommandExecutionOptions options(ToolDefinition definition) {
        return new CommandExecutionOptions(definition.timeoutMs(), definition.outputLimitBytes());
    }

    protected boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}

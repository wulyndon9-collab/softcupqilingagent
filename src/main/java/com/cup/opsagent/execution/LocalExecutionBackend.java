package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolRegistry;

public final class LocalExecutionBackend implements ExecutionBackend {

    private final ToolRegistry toolRegistry;

    public LocalExecutionBackend(ToolRegistry toolRegistry) {
        this.toolRegistry = toolRegistry;
    }

    @Override
    public ToolExecutionResult execute(ToolCall toolCall) {
        return toolRegistry.findTool(toolCall.toolName())
                .orElseThrow(() -> new IllegalArgumentException("tool not found: " + toolCall.toolName()))
                .execute(toolCall);
    }

    @Override
    public String backendType() {
        return "local";
    }
}

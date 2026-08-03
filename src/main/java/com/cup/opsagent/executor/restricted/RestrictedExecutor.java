package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.tool.core.ToolExecutionResult;

public interface RestrictedExecutor {
    ToolExecutionResult execute(RestrictedExecutionRequest request);

    String executorType();
}

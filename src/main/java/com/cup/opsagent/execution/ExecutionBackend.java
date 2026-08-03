package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolExecutionResult;

/**
 * Tool execution trust boundary. A production deployment may replace the local bean with a remote,
 * mutually authenticated executor adapter without changing approval or worker state transitions.
 */
public interface ExecutionBackend {

    ToolExecutionResult execute(ToolCall toolCall);

    default BackendCancellation requestCancellation(String executionId) {
        return BackendCancellation.UNSUPPORTED;
    }

    default String backendType() {
        return "custom";
    }

    enum BackendCancellation {
        ACCEPTED,
        ALREADY_FINISHED,
        UNSUPPORTED,
        UNKNOWN
    }
}

package com.cup.opsagent.execution;

public enum RecoveryResolution {
    CONFIRMED_SUCCEEDED(ExecutionStatus.SUCCEEDED, true),
    CONFIRMED_FAILED(ExecutionStatus.FAILED, false),
    CONFIRMED_CANCELLED(ExecutionStatus.CANCELLED, false);

    private final ExecutionStatus status;
    private final boolean executionSuccess;

    RecoveryResolution(ExecutionStatus status, boolean executionSuccess) {
        this.status = status;
        this.executionSuccess = executionSuccess;
    }

    public ExecutionStatus status() {
        return status;
    }

    public boolean executionSuccess() {
        return executionSuccess;
    }
}

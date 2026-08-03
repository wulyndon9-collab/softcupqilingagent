package com.cup.opsagent.execution;

public enum ExecutionStatus {
    PENDING,
    CLAIMED,
    RUNNING,
    SUCCEEDED,
    VERIFICATION_FAILED,
    FAILED,
    RECOVERY_REQUIRED,
    CANCELLED;

    public boolean terminal() {
        return this == SUCCEEDED
                || this == VERIFICATION_FAILED
                || this == FAILED
                || this == RECOVERY_REQUIRED
                || this == CANCELLED;
    }
}

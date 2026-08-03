package com.cup.opsagent.execution;

public record ExecutionOutcome(ExecutionRecord execution, boolean duplicate) {
}

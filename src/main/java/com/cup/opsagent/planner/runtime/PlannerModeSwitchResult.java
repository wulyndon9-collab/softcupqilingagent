package com.cup.opsagent.planner.runtime;

public record PlannerModeSwitchResult(
        PlannerDescriptor previous,
        PlannerRuntimeStatus current,
        boolean changed
) {
}

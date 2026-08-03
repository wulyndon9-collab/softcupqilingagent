package com.cup.opsagent.agent.model;

import com.cup.opsagent.planner.runtime.PlannerDescriptor;

public record PlanningMetadata(
        String mode,
        String planner,
        String provider,
        String model,
        long generation
) {
    public static PlanningMetadata from(PlannerDescriptor descriptor) {
        if (descriptor == null) {
            return new PlanningMetadata("UNKNOWN", "", "", "", 0);
        }
        return new PlanningMetadata(
                descriptor.mode().name(),
                descriptor.planner(),
                descriptor.provider(),
                descriptor.model(),
                descriptor.generation()
        );
    }
}

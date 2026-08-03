package com.cup.opsagent.planner.runtime;

import java.time.Instant;

public record PlannerDescriptor(
        PlannerRuntimeMode mode,
        String planner,
        String provider,
        String model,
        long generation,
        Instant activatedAt,
        String activatedBy
) {
    public PlannerDescriptor {
        mode = mode == null ? PlannerRuntimeMode.DEMO : mode;
        planner = safe(planner);
        provider = safe(provider);
        model = safe(model);
        activatedAt = activatedAt == null ? Instant.now() : activatedAt;
        activatedBy = safe(activatedBy);
    }

    public boolean usesRealLlm() {
        return mode == PlannerRuntimeMode.REAL_LLM;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

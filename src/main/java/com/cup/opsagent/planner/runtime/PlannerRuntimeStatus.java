package com.cup.opsagent.planner.runtime;

import java.time.Instant;
import java.util.List;

public record PlannerRuntimeStatus(
        PlannerRuntimeMode activeMode,
        String activePlanner,
        String activeProvider,
        String activeModel,
        long generation,
        Instant changedAt,
        String changedBy,
        boolean switchAllowed,
        List<PlannerRuntimeMode> availableModes,
        boolean realModeReady,
        String realProvider,
        String realModel,
        String realBaseUrlHost,
        boolean apiKeyConfigured,
        String realModeUnavailableReason
) {
    public PlannerRuntimeStatus {
        availableModes = availableModes == null ? List.of() : List.copyOf(availableModes);
        activePlanner = safe(activePlanner);
        activeProvider = safe(activeProvider);
        activeModel = safe(activeModel);
        changedBy = safe(changedBy);
        realProvider = safe(realProvider);
        realModel = safe(realModel);
        realBaseUrlHost = safe(realBaseUrlHost);
        realModeUnavailableReason = safe(realModeUnavailableReason);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

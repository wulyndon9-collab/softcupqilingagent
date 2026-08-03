package com.cup.opsagent.agent.model;

public record OrchestrationMetadata(
        int roundsCompleted,
        int maxRounds,
        int totalSteps,
        int maxTotalSteps,
        String terminationReason
) {
}

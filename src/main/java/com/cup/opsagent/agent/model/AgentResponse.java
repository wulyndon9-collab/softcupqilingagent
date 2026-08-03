package com.cup.opsagent.agent.model;

import java.time.Instant;
import java.util.List;

public record AgentResponse(
        String traceId,
        String status,
        String answer,
        List<StepResult> steps,
        Instant startedAt,
        Instant endedAt,
        PlanningMetadata planning,
        OrchestrationMetadata orchestration
) {
    public AgentResponse(
            String traceId,
            String status,
            String answer,
            List<StepResult> steps,
            Instant startedAt,
            Instant endedAt,
            PlanningMetadata planning
    ) {
        this(traceId, status, answer, steps, startedAt, endedAt, planning, null);
    }

    public AgentResponse(
            String traceId,
            String status,
            String answer,
            List<StepResult> steps,
            Instant startedAt,
            Instant endedAt
    ) {
        this(traceId, status, answer, steps, startedAt, endedAt, null, null);
    }
}

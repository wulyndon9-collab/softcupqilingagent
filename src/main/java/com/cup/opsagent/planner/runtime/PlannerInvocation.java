package com.cup.opsagent.planner.runtime;

import com.cup.opsagent.agent.model.TaskPlan;
import com.cup.opsagent.planner.TaskPlanner;
import com.cup.opsagent.planner.TraceAwareTaskPlanner;

public record PlannerInvocation(PlannerDescriptor descriptor, TaskPlanner delegate) {

    public TaskPlan plan(String traceId, String userInput) {
        if (delegate instanceof TraceAwareTaskPlanner traceAwareTaskPlanner) {
            return traceAwareTaskPlanner.plan(traceId, userInput);
        }
        return delegate.plan(userInput);
    }
}

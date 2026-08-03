package com.cup.opsagent.observability;

import com.cup.opsagent.execution.ExecutionStatus;

import java.time.Duration;

/**
 * Low-cardinality operational metrics emitted at security and persistence boundaries.
 * Implementations must never use actor, trace, request, or execution identifiers as tags.
 */
public interface OpsMetrics {

    OpsMetrics NOOP = new OpsMetrics() { };

    default void authentication(String outcome) { }

    default void approvalRequested() { }

    default void approvalDecision(String decision, String outcome) { }

    default void leaseConsumption(String outcome) { }

    default void executionRequested(boolean duplicate) { }

    default void executionClaimed() { }

    default void executionCompleted(ExecutionStatus status, Duration duration) { }

    default void executionRecovery(String outcome) { }

    default void workerCycle(String cycle, String outcome, int recovered) { }

    default void auditIntegrity(String outcome) { }

    default void auditAnchor(String outcome) { }

    default void ragRetrieval(String outcome, Duration duration) { }
}

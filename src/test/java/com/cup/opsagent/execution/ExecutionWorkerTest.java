package com.cup.opsagent.execution;

import com.cup.opsagent.observability.ExecutionWorkerHealthIndicator;
import com.cup.opsagent.observability.OpsMetrics;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionWorkerTest {

    @Test
    void recordsSuccessfulPollAndRecoveryScan() {
        ExecutionCoordinator coordinator = mock(ExecutionCoordinator.class);
        OpsMetrics metrics = mock(OpsMetrics.class);
        ExecutionWorkerHealthIndicator health = mock(ExecutionWorkerHealthIndicator.class);
        when(coordinator.recoverExpiredWorkerLocks()).thenReturn(2);
        ExecutionWorker worker = new ExecutionWorker(coordinator, metrics, health);

        worker.processNext();
        worker.recoverExpiredLocks();

        verify(metrics).workerCycle("poll", "success", 0);
        verify(metrics).workerCycle("recovery_scan", "success", 2);
        verify(health).success("poll");
        verify(health).success("recovery_scan");
    }

    @Test
    void catchesWorkerFailureAndMarksHealthWithoutLeakingExceptionText() {
        ExecutionCoordinator coordinator = mock(ExecutionCoordinator.class);
        OpsMetrics metrics = mock(OpsMetrics.class);
        ExecutionWorkerHealthIndicator health = mock(ExecutionWorkerHealthIndicator.class);
        when(coordinator.runNextPending()).thenThrow(new IllegalStateException("password=must-not-be-logged"));
        ExecutionWorker worker = new ExecutionWorker(coordinator, metrics, health);

        worker.processNext();

        verify(metrics).workerCycle("poll", "failure", 0);
        verify(health).failure();
    }
}

package com.cup.opsagent.observability;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionWorkerHealthIndicatorTest {

    @Test
    void becomesDownAfterThreeConsecutiveFailuresAndRecoversOnSuccess() {
        ExecutionWorkerHealthIndicator indicator = new ExecutionWorkerHealthIndicator();

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails()).containsEntry("state", "STARTING");

        indicator.failure();
        indicator.failure();
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails()).containsEntry("state", "STARTING");

        indicator.failure();
        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(indicator.health().getDetails()).containsEntry("consecutiveFailures", 3);

        indicator.success("poll");
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails())
                .containsEntry("state", "RUNNING")
                .containsEntry("consecutiveFailures", 0)
                .containsKey("lastPollSuccess");
    }
}

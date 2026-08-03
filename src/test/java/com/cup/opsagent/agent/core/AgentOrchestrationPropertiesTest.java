package com.cup.opsagent.agent.core;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentOrchestrationPropertiesTest {

    @Test
    void shouldUseBoundedIndustrialDefaults() {
        AgentOrchestrationProperties properties = new AgentOrchestrationProperties();

        properties.validate();

        assertThat(properties.getMaxRounds()).isEqualTo(4);
        assertThat(properties.getMaxStepsPerRound()).isEqualTo(10);
        assertThat(properties.getMaxTotalSteps()).isEqualTo(20);
        assertThat(properties.getMaxPlanningRetriesPerRound()).isEqualTo(1);
    }

    @Test
    void shouldRejectUnsafeOrInconsistentBudgets() {
        AgentOrchestrationProperties properties = new AgentOrchestrationProperties();
        properties.setMaxRounds(0);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRounds");

        properties.setMaxRounds(4);
        properties.setMaxTotalSteps(4);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTotalSteps");
    }
}

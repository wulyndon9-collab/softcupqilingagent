package com.cup.opsagent.planner.runtime;

import com.cup.opsagent.agent.model.TaskPlan;
import com.cup.opsagent.planner.TaskPlanner;
import com.cup.opsagent.planner.llm.PlannerMode;
import com.cup.opsagent.planner.llm.provider.LlmProviderProperties;
import com.cup.opsagent.tool.core.RiskLevel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeTaskPlannerTest {

    @Test
    void shouldAtomicallySwitchAfterPlanningOnlyPreflight() {
        AtomicInteger realCalls = new AtomicInteger();
        RuntimeTaskPlanner planner = planner(
                input -> plan("demo"),
                input -> {
                    realCalls.incrementAndGet();
                    return plan("real");
                },
                true
        );
        PlannerInvocation capturedBeforeSwitch = planner.captureInvocation();

        PlannerModeSwitchResult result = planner.switchMode(PlannerRuntimeMode.REAL_LLM, "admin-1");

        assertThat(result.changed()).isTrue();
        assertThat(result.current().activeMode()).isEqualTo(PlannerRuntimeMode.REAL_LLM);
        assertThat(result.current().generation()).isEqualTo(2);
        assertThat(realCalls).hasValue(1);
        assertThat(capturedBeforeSwitch.plan("trace-old", "request").summary()).isEqualTo("demo");
        assertThat(planner.captureInvocation().plan("trace-new", "request").summary()).isEqualTo("real");
        assertThat(realCalls).hasValue(2);

        RuntimeTaskPlanner fakeDemo = new RuntimeTaskPlanner(
                input -> plan("fake-demo"),
                input -> plan("real"),
                properties(),
                PlannerMode.FAKE_LLM,
                "safeops-fake-llm",
                "demo-json-planner-v1",
                true
        );
        fakeDemo.switchMode(PlannerRuntimeMode.REAL_LLM, "admin-1");
        fakeDemo.switchMode(PlannerRuntimeMode.DEMO, "admin-1");
        assertThat(fakeDemo.status().activePlanner()).isEqualTo("FAKE_LLM");
        assertThat(fakeDemo.status().activeProvider()).isEqualTo("safeops-fake-llm");
        assertThat(fakeDemo.status().activeModel()).isEqualTo("demo-json-planner-v1");
        assertThat(fakeDemo.plan("request").summary()).isEqualTo("fake-demo");

        AtomicInteger startupRealCalls = new AtomicInteger();
        RuntimeTaskPlanner startupReal = new RuntimeTaskPlanner(
                input -> plan("demo"),
                input -> {
                    startupRealCalls.incrementAndGet();
                    return plan("real");
                },
                properties(),
                PlannerMode.LLM,
                "safeops-deterministic",
                "rule-planner-v1",
                false
        );
        assertThat(startupRealCalls).hasValue(1);
        assertThat(startupReal.status().activeMode()).isEqualTo(PlannerRuntimeMode.REAL_LLM);
    }

    @Test
    void shouldKeepPreviousGenerationWhenRealPreflightFails() {
        RuntimeTaskPlanner planner = planner(
                input -> plan("demo"),
                input -> {
                    throw new IllegalStateException("provider unavailable");
                },
                true
        );

        assertThatThrownBy(() -> planner.switchMode(PlannerRuntimeMode.REAL_LLM, "admin-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("provider unavailable");

        assertThat(planner.status().activeMode()).isEqualTo(PlannerRuntimeMode.DEMO);
        assertThat(planner.status().generation()).isEqualTo(1);
        assertThat(planner.plan("request").summary()).isEqualTo("demo");

        assertThatThrownBy(() -> new RuntimeTaskPlanner(
                input -> plan("demo"),
                input -> {
                    throw new IllegalStateException("startup provider unavailable");
                },
                properties(),
                PlannerMode.LLM,
                "safeops-deterministic",
                "rule-planner-v1",
                false
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("startup provider unavailable");
    }

    @Test
    void shouldFailClosedWhenRealConfigurationIsMissingOrSwitchingIsDisabled() {
        LlmProviderProperties missing = new LlmProviderProperties();
        RuntimeTaskPlanner missingConfig = new RuntimeTaskPlanner(
                input -> plan("demo"),
                input -> plan("real"),
                missing,
                PlannerMode.RULE,
                "safeops-deterministic",
                "rule-planner-v1",
                true
        );
        assertThat(missingConfig.status().realModeReady()).isFalse();
        assertThatThrownBy(() -> missingConfig.switchMode(PlannerRuntimeMode.REAL_LLM, "admin-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not ready");

        RuntimeTaskPlanner disabled = planner(input -> plan("demo"), input -> plan("real"), false);
        assertThatThrownBy(() -> disabled.switchMode(PlannerRuntimeMode.REAL_LLM, "admin-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("disabled");
    }

    @Test
    void statusMustNeverExposeApiKey() {
        RuntimeTaskPlanner planner = planner(input -> plan("demo"), input -> plan("real"), true);

        assertThat(planner.status().apiKeyConfigured()).isTrue();
        assertThat(planner.status().toString()).doesNotContain("nonstandard-secret-value");
    }

    private RuntimeTaskPlanner planner(TaskPlanner demo, TaskPlanner real, boolean switchingEnabled) {
        return new RuntimeTaskPlanner(
                demo,
                real,
                properties(),
                PlannerMode.RULE,
                "safeops-deterministic",
                "rule-planner-v1",
                switchingEnabled
        );
    }

    private LlmProviderProperties properties() {
        LlmProviderProperties properties = new LlmProviderProperties();
        properties.setProvider("openai-compatible");
        properties.setBaseUrl("https://llm.example.test/v1");
        properties.setApiKey("nonstandard-secret-value");
        properties.setModel("ops-planner-v1");
        properties.setResponseFormatJsonObject(false);
        return properties;
    }

    private TaskPlan plan(String summary) {
        return new TaskPlan("DIAGNOSTIC", summary, RiskLevel.LOW, List.of());
    }
}

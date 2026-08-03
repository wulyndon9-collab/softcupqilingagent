package com.cup.opsagent.planner;

import com.cup.opsagent.planner.llm.FakeLlmPlannerClient;
import com.cup.opsagent.planner.llm.LlmJsonTaskPlanner;
import com.cup.opsagent.planner.llm.LlmPlannerClient;
import com.cup.opsagent.planner.llm.PlannerMode;
import com.cup.opsagent.planner.llm.provider.LlmProviderProperties;
import com.cup.opsagent.planner.runtime.RuntimeTaskPlanner;
import com.cup.opsagent.rag.AuditedRagAugmentor;
import com.cup.opsagent.rag.RagProperties;
import com.cup.opsagent.tool.core.ToolRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
public class PlannerConfiguration {

    TaskPlanner taskPlanner(
            RuleBasedTaskPlanner ruleBasedTaskPlanner,
            FakeLlmPlannerClient fakeLlmPlannerClient,
            LlmPlannerClient langChain4jLlmPlannerClient,
            ToolRegistry toolRegistry,
            ObjectMapper objectMapper,
            RagProperties ragProperties,
            AuditedRagAugmentor auditedRagAugmentor,
            String plannerMode
    ) {
        return switch (PlannerMode.from(plannerMode)) {
            case RULE -> ruleBasedTaskPlanner;
            case FAKE_LLM -> new LlmJsonTaskPlanner(fakeLlmPlannerClient, toolRegistry, objectMapper);
            case LLM -> new LlmJsonTaskPlanner(
                    langChain4jLlmPlannerClient,
                    toolRegistry,
                    objectMapper,
                    ragProperties,
                    auditedRagAugmentor
            );
        };
    }

    @Bean
    @Primary
    public RuntimeTaskPlanner taskPlanner(
            RuleBasedTaskPlanner ruleBasedTaskPlanner,
            FakeLlmPlannerClient fakeLlmPlannerClient,
            @org.springframework.beans.factory.annotation.Qualifier("langChain4jLlmPlannerClient")
            LlmPlannerClient langChain4jLlmPlannerClient,
            LlmProviderProperties llmProviderProperties,
            ToolRegistry toolRegistry,
            ObjectMapper objectMapper,
            RagProperties ragProperties,
            AuditedRagAugmentor auditedRagAugmentor,
            @Value("${ops-agent.planner.mode:rule}") String plannerMode,
            @Value("${ops-agent.planner.runtime-switch-enabled:false}") boolean runtimeSwitchEnabled,
            org.springframework.core.env.Environment environment
    ) {
        PlannerMode mode = PlannerMode.from(plannerMode);
        TaskPlanner fakeLlmPlanner = new LlmJsonTaskPlanner(fakeLlmPlannerClient, toolRegistry, objectMapper);
        TaskPlanner demoPlanner = mode == PlannerMode.FAKE_LLM ? fakeLlmPlanner : ruleBasedTaskPlanner;
        TaskPlanner realPlanner = new LlmJsonTaskPlanner(
                langChain4jLlmPlannerClient,
                toolRegistry,
                objectMapper,
                ragProperties,
                auditedRagAugmentor
        );
        boolean production = environment != null && environment.matchesProfiles("prod");
        return new RuntimeTaskPlanner(
                demoPlanner,
                realPlanner,
                llmProviderProperties,
                mode,
                mode == PlannerMode.FAKE_LLM ? "safeops-fake-llm" : "safeops-deterministic",
                mode == PlannerMode.FAKE_LLM ? "demo-json-planner-v1" : "rule-planner-v1",
                runtimeSwitchEnabled && !production
        );
    }
}

package com.cup.opsagent.planner.llm.provider;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmProviderProfilesTest {

    @Test
    void glmProfileUsesDocumentedDeterministicAndThinkingFields() {
        LlmProviderProperties properties = properties("bigmodel");
        properties.setThinkingMode("disabled");

        properties.validateForLlmMode();

        assertThat(LlmProviderProfiles.resolve("bigmodel").customParameters(properties))
                .containsEntry("do_sample", false)
                .containsEntry("thinking", java.util.Map.of("type", "disabled"));
        assertThat(LlmProviderProfiles.resolve("bigmodel").sendTemperature(properties)).isFalse();
    }

    @Test
    void qwenProfileUsesEnableThinkingInsteadOfOpenAiExtension() {
        LlmProviderProperties properties = properties("qwen");
        properties.setThinkingMode("enabled");

        assertThat(LlmProviderProfiles.resolve("qwen").customParameters(properties))
                .containsEntry("enable_thinking", true);
    }

    @Test
    void genericCompatibleProfileFailsClosedForUnverifiedJsonMode() {
        LlmProviderProperties properties = properties("openai-compatible");

        assertThatThrownBy(properties::validateForLlmMode)
                .isInstanceOf(LlmProviderException.class)
                .hasMessageContaining("no verified JSON-object");
    }

    private LlmProviderProperties properties(String provider) {
        LlmProviderProperties properties = new LlmProviderProperties();
        properties.setProvider(provider);
        properties.setBaseUrl("https://api.example.com/v1");
        properties.setApiKey("test-key");
        properties.setModel("test-model");
        return properties;
    }
}

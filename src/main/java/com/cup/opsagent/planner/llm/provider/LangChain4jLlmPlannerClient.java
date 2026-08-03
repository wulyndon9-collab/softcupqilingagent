package com.cup.opsagent.planner.llm.provider;

import com.cup.opsagent.planner.llm.LlmPlannerClient;
import com.cup.opsagent.planner.llm.provider.dto.OpenAiChatMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * LangChain4j adapter for OpenAI and OpenAI-compatible chat endpoints.
 *
 * <p>It deliberately returns text rather than invoking tools directly: every
 * proposed tool call must still pass {@code LlmPlanValidator}, policy, audit,
 * and approval checks in the SafeOps domain layer.</p>
 */
@Component
public class LangChain4jLlmPlannerClient implements LlmPlannerClient {

    private final LlmProviderProperties properties;
    private final LlmPromptFactory promptFactory;

    public LangChain4jLlmPlannerClient(LlmProviderProperties properties, LlmPromptFactory promptFactory) {
        this.properties = properties;
        this.promptFactory = promptFactory;
    }

    @Override
    public String createPlanJson(String userInput) {
        return createPlanJson(userInput, null);
    }

    @Override
    public String createPlanJson(String userInput, String ragContext) {
        properties.validateForLlmMode();
        try {
            OpenAiChatModel chatModel = model();
            List<ChatMessage> messages = messages(userInput, ragContext);
            Map<String, Object> customParameters = profile().customParameters(properties);
            if (customParameters.isEmpty()) {
                return chatModel.chat(messages).aiMessage().text();
            }
            return chatModel.chat(dev.langchain4j.model.chat.request.ChatRequest.builder()
                    .messages(messages)
                    .parameters(OpenAiChatRequestParameters.builder()
                            .customParameters(customParameters)
                            .build())
                    .build()).aiMessage().text();
        } catch (LlmProviderException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new LlmProviderException(
                    LlmProviderErrorCode.LLM_PROVIDER_SERVER_ERROR,
                    "LangChain4j chat request failed",
                    exception
            );
        }
    }

    private OpenAiChatModel model() {
        LlmProviderProfiles.Profile profile = profile();
        var builder = OpenAiChatModel.builder()
                .baseUrl(trimTrailingSlash(properties.getBaseUrl()))
                .apiKey(properties.getApiKey())
                .modelName(properties.getModel())
                .maxTokens(properties.getMaxOutputTokens())
                .timeout(Duration.ofMillis(Math.max(properties.getConnectTimeoutMs(), properties.getReadTimeoutMs())))
                .responseFormat(properties.isResponseFormatJsonObject() ? ResponseFormat.JSON : ResponseFormat.TEXT);
        if (profile.sendTemperature(properties)) {
            builder.temperature(properties.getTemperature());
        }
        return builder.build();
    }

    private LlmProviderProfiles.Profile profile() {
        return LlmProviderProfiles.resolve(properties.getProvider());
    }

    private List<ChatMessage> messages(String userInput, String ragContext) {
        List<OpenAiChatMessage> source = ragContext == null
                ? promptFactory.createMessages(userInput)
                : promptFactory.createMessages(userInput, ragContext);
        return source.stream().map(this::toLangChainMessage).toList();
    }

    private ChatMessage toLangChainMessage(OpenAiChatMessage message) {
        if ("system".equalsIgnoreCase(message.role())) {
            return SystemMessage.from(message.content());
        }
        return UserMessage.from(message.content());
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}

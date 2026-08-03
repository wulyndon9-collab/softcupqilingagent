package com.cup.opsagent.planner.llm.provider.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAiChoice(
        OpenAiChatMessage message,
        @JsonDeserialize(using = FlexibleTextContentDeserializer.class) String text
) {
    public OpenAiChoice(OpenAiChatMessage message) {
        this(message, null);
    }
}

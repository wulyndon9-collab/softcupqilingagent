package com.cup.opsagent.planner.llm.provider.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAiChatMessage(
        String role,
        @JsonDeserialize(using = FlexibleTextContentDeserializer.class) String content
) {
}

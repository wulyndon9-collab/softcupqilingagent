package com.cup.opsagent.planner.llm.provider.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * OpenAI-compatible providers commonly add usage, request-id, reasoning, and
 * vendor telemetry fields.  The SafeOps planner consumes only choices and
 * must remain compatible with those additive response extensions.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAiChatCompletionResponse(
        List<OpenAiChoice> choices
) {
}

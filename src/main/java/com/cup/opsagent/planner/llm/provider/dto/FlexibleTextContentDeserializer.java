package com.cup.opsagent.planner.llm.provider.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Normalizes the text-bearing content variants used by OpenAI-compatible chat
 * providers.  Transport metadata and non-text content parts are deliberately
 * ignored; the resulting text is still parsed and validated as a SafeOps plan.
 */
public final class FlexibleTextContentDeserializer extends JsonDeserializer<String> {

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        return extractText(parser.readValueAsTree());
    }

    private String extractText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : node) {
                String text = extractTextPart(item);
                if (text != null && !text.isBlank()) {
                    parts.add(text);
                }
            }
            return parts.isEmpty() ? null : String.join("", parts);
        }
        return extractTextPart(node);
    }

    private String extractTextPart(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (!node.isObject()) {
            return null;
        }
        JsonNode text = node.get("text");
        if (text != null && text.isTextual()) {
            return text.textValue();
        }
        if (text != null && text.isObject()) {
            JsonNode value = text.get("value");
            if (value != null && value.isTextual()) {
                return value.textValue();
            }
        }
        JsonNode content = node.get("content");
        return content != null && content.isTextual() ? content.textValue() : null;
    }
}

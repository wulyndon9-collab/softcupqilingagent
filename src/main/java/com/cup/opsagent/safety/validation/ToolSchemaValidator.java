package com.cup.opsagent.safety.validation;

import com.cup.opsagent.tool.core.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class ToolSchemaValidator {

    private static final int MAX_ARGUMENTS = 32;

    @SuppressWarnings("unchecked")
    public SchemaValidationResult validate(ToolDefinition definition, Map<String, Object> arguments) {
        if (definition == null) {
            return SchemaValidationResult.invalid("SCHEMA-UNKNOWN-TOOL", "tool definition is required");
        }
        Map<String, Object> safeArguments = arguments == null ? Map.of() : arguments;
        if (safeArguments.size() > MAX_ARGUMENTS) {
            return SchemaValidationResult.invalid("SCHEMA-TOO-MANY-ARGUMENTS", "too many tool arguments");
        }
        Map<String, Object> schema = definition.inputSchema();
        Map<String, Object> properties = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
        List<String> required = (List<String>) schema.getOrDefault("required", List.of());
        List<String> ruleIds = new ArrayList<>();
        List<String> reasons = new ArrayList<>();

        for (String key : safeArguments.keySet()) {
            if (!properties.containsKey(key)) {
                ruleIds.add("SCHEMA-ADDITIONAL-PROPERTY");
                reasons.add("unsupported argument: " + key);
            }
        }
        for (String key : required) {
            if (!safeArguments.containsKey(key) || safeArguments.get(key) == null) {
                ruleIds.add("SCHEMA-REQUIRED");
                reasons.add("required argument is missing: " + key);
            }
        }
        for (Map.Entry<String, Object> argument : safeArguments.entrySet()) {
            Object rawProperty = properties.get(argument.getKey());
            if (rawProperty instanceof Map<?, ?> property) {
                validateValue(argument.getKey(), argument.getValue(), (Map<String, Object>) property, ruleIds, reasons);
            }
        }
        return ruleIds.isEmpty()
                ? SchemaValidationResult.allowed()
                : new SchemaValidationResult(false, ruleIds.stream().distinct().toList(), reasons);
    }

    private void validateValue(
            String key,
            Object value,
            Map<String, Object> property,
            List<String> ruleIds,
            List<String> reasons
    ) {
        if (value == null) {
            return;
        }
        String type = String.valueOf(property.get("type"));
        boolean typeValid = switch (type) {
            case "string" -> value instanceof String;
            case "integer" -> value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long;
            case "boolean" -> value instanceof Boolean;
            case "object" -> value instanceof Map<?, ?>;
            case "array" -> value instanceof List<?>;
            default -> false;
        };
        if (!typeValid) {
            ruleIds.add("SCHEMA-TYPE");
            reasons.add("argument has wrong type: " + key);
            return;
        }
        if (value instanceof String text) {
            int maxLength = number(property.get("maxLength"), 4096);
            if (text.length() > maxLength) {
                ruleIds.add("SCHEMA-MAX-LENGTH");
                reasons.add("argument exceeds maximum length: " + key);
            }
            if (property.get("enum") instanceof List<?> values && !values.contains(text)) {
                ruleIds.add("SCHEMA-ENUM");
                reasons.add("argument is not an allowed enum value: " + key);
            }
        }
        if (value instanceof Number number) {
            long numeric = number.longValue();
            long minimum = number(property.get("minimum"), Long.MIN_VALUE);
            long maximum = number(property.get("maximum"), Long.MAX_VALUE);
            if (numeric < minimum || numeric > maximum) {
                ruleIds.add("SCHEMA-RANGE");
                reasons.add("argument is outside the allowed range: " + key);
            }
        }
    }

    private int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private long number(Object value, long fallback) {
        return value instanceof Number number ? number.longValue() : fallback;
    }
}

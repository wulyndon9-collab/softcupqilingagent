package com.cup.opsagent.tool.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ToolSchemas {

    private ToolSchemas() {
    }

    public static Map<String, Object> objectSchema(
            Map<String, ? extends Map<String, Object>> properties,
            List<String> required
    ) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> stableProperties = new LinkedHashMap<>();
        properties.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> stableProperties.put(entry.getKey(), immutableMap(entry.getValue())));
        schema.put("properties", Collections.unmodifiableMap(stableProperties));
        schema.put("required", List.copyOf(required == null ? List.of() : required));
        schema.put("additionalProperties", false);
        return Collections.unmodifiableMap(schema);
    }

    public static Map<String, Object> emptyObjectSchema() {
        return objectSchema(Map.of(), List.of());
    }

    public static Map<String, Object> stringProperty(String description, int maxLength) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "string");
        property.put("description", description);
        property.put("maxLength", maxLength);
        return Collections.unmodifiableMap(property);
    }

    public static Map<String, Object> integerProperty(String description, int minimum, int maximum) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "integer");
        property.put("description", description);
        property.put("minimum", minimum);
        property.put("maximum", maximum);
        return Collections.unmodifiableMap(property);
    }

    public static Map<String, Object> enumProperty(String description, List<String> values) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "string");
        property.put("description", description);
        property.put("enum", List.copyOf(values));
        return Collections.unmodifiableMap(property);
    }

    public static Map<String, Object> evidenceOutputSchema() {
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        properties.put("collectedAt", stringProperty("UTC collection timestamp", 64));
        properties.put("hostId", stringProperty("Stable non-secret host identifier", 128));
        properties.put("toolName", stringProperty("Registered tool name", 128));
        properties.put("truncated", Map.of("type", "boolean"));
        properties.put("redacted", Map.of("type", "boolean"));
        properties.put("evidenceHash", stringProperty("SHA-256 evidence digest", 64));
        properties.put("data", Map.of("type", "object", "additionalProperties", true));
        return objectSchema(properties, List.of(
                "collectedAt", "hostId", "toolName", "truncated", "redacted", "evidenceHash", "data"
        ));
    }

    public static Map<String, Object> fromLegacy(Map<String, String> legacy) {
        if (legacy == null || legacy.isEmpty()) {
            return emptyObjectSchema();
        }
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        legacy.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            String description = entry.getValue() == null ? "" : entry.getValue();
            Map<String, Object> property;
            if (description.toLowerCase().contains("integer")) {
                property = integerProperty(description, Integer.MIN_VALUE, Integer.MAX_VALUE);
            } else {
                property = stringProperty(description, 256);
            }
            properties.put(entry.getKey(), property);
            if (description.toLowerCase().contains("required")) {
                required.add(entry.getKey());
            }
        });
        return objectSchema(properties, required);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> immutableMap(Map<String, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                copy.put(entry.getKey(), immutableMap((Map<String, ?>) nested));
            } else if (value instanceof List<?> list) {
                copy.put(entry.getKey(), List.copyOf(list));
            } else {
                copy.put(entry.getKey(), value);
            }
        });
        return Collections.unmodifiableMap(copy);
    }
}

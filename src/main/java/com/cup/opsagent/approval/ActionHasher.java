package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.lang.reflect.Array;

public final class ActionHasher {

    private static final int MAX_DEPTH = 16;
    private static final int MAX_COLLECTION_SIZE = 128;
    private static final int MAX_NODES = 4_096;
    private static final int MAX_STRING_LENGTH = 16_384;
    private static final int MAX_TOTAL_STRING_CHARACTERS = 262_144;

    private ActionHasher() {
    }

    public static String hash(String toolName, Map<String, Object> arguments, RiskLevel riskLevel) {
        return sha256(canonicalAction(toolName, arguments, riskLevel));
    }

    static String canonicalAction(String toolName, Map<String, Object> arguments, RiskLevel riskLevel) {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName must not be blank");
        }
        if (riskLevel == null) {
            throw new IllegalArgumentException("riskLevel must not be null");
        }
        if (toolName.length() > 128) {
            throw new IllegalArgumentException("toolName exceeds canonicalization limit");
        }
        return "toolName=" + escape(toolName.trim())
                + "|riskLevel=" + riskLevel.name()
                + "|arguments=" + canonicalValue(
                        arguments == null ? Map.of() : arguments,
                        new CanonicalBudget(MAX_NODES, MAX_TOTAL_STRING_CHARACTERS), 0);
    }

    private static String canonicalValue(Object value, CanonicalBudget budget, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("action arguments exceed maximum nesting depth");
        }
        budget.consumeNode();
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            requireCollectionSize(map.size());
            List<? extends Map.Entry<?, ?>> entries = map.entrySet().stream()
                    .peek(entry -> requireStringKey(entry.getKey()))
                    .sorted(Comparator.comparing(entry -> (String) entry.getKey()))
                    .toList();
            StringBuilder result = new StringBuilder("{");
            for (int index = 0; index < entries.size(); index++) {
                Map.Entry<?, ?> entry = entries.get(index);
                String key = (String) entry.getKey();
                budget.consumeString(key);
                if (index > 0) {
                    result.append(',');
                }
                result.append(jsonString(key)).append(':')
                        .append(canonicalValue(entry.getValue(), budget, depth + 1));
            }
            return result.append('}').toString();
        }
        if (value instanceof List<?> list) {
            requireCollectionSize(list.size());
            StringBuilder result = new StringBuilder("[");
            for (int index = 0; index < list.size(); index++) {
                if (index > 0) {
                    result.append(',');
                }
                result.append(canonicalValue(list.get(index), budget, depth + 1));
            }
            return result.append(']').toString();
        }
        if (value instanceof String string) {
            budget.consumeString(string);
            return jsonString(string);
        }
        if (value instanceof Number number) {
            return canonicalNumber(number);
        }
        if (value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Enum<?> enumValue) {
            return jsonString(enumValue.name());
        }
        if (value.getClass().isArray()) {
            requireCollectionSize(Array.getLength(value));
            StringBuilder result = new StringBuilder("[");
            for (int index = 0; index < Array.getLength(value); index++) {
                if (index > 0) {
                    result.append(',');
                }
                result.append(canonicalValue(Array.get(value, index), budget, depth + 1));
            }
            return result.append(']').toString();
        }
        throw new IllegalArgumentException("unsupported action argument type: " + value.getClass().getName());
    }

    private static void requireStringKey(Object key) {
        if (!(key instanceof String)) {
            throw new IllegalArgumentException("action argument object keys must be strings");
        }
    }

    private static void requireCollectionSize(int size) {
        if (size > MAX_COLLECTION_SIZE) {
            throw new IllegalArgumentException("action argument collection exceeds maximum size");
        }
    }

    private static String canonicalNumber(Number number) {
        if ((number instanceof Double doubleValue && !Double.isFinite(doubleValue))
                || (number instanceof Float floatValue && !Float.isFinite(floatValue))) {
            throw new IllegalArgumentException("action argument numbers must be finite");
        }
        try {
            String text = number.toString();
            if (text.length() > 256) {
                throw new IllegalArgumentException("action argument number exceeds canonicalization limit");
            }
            BigDecimal decimal = new BigDecimal(text).stripTrailingZeros();
            return decimal.signum() == 0 ? "0" : decimal.toPlainString();
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("invalid action argument number", exception);
        }
    }

    private static final class CanonicalBudget {
        private int remainingNodes;
        private int remainingCharacters;

        private CanonicalBudget(int remainingNodes, int remainingCharacters) {
            this.remainingNodes = remainingNodes;
            this.remainingCharacters = remainingCharacters;
        }

        private void consumeNode() {
            remainingNodes--;
            if (remainingNodes < 0) {
                throw new IllegalArgumentException("action arguments exceed canonicalization node budget");
            }
        }

        private void consumeString(String value) {
            if (value.length() > MAX_STRING_LENGTH) {
                throw new IllegalArgumentException("action argument string exceeds canonicalization limit");
            }
            remainingCharacters -= value.length();
            if (remainingCharacters < 0) {
                throw new IllegalArgumentException("action arguments exceed canonicalization character budget");
            }
        }
    }

    private static String jsonString(String value) {
        StringBuilder result = new StringBuilder(value.length() + 2).append('"');
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\b' -> result.append("\\b");
                case '\f' -> result.append("\\f");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (current < 0x20) {
                        result.append(String.format("\\u%04x", (int) current));
                    } else {
                        result.append(current);
                    }
                }
            }
        }
        return result.append('"').toString();
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("|", "\\|")
                .replace(":", "\\:")
                .replace(",", "\\,");
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte current : bytes) {
                builder.append(String.format("%02x", current));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}

package com.cup.opsagent.planner.llm.provider;

import java.util.regex.Pattern;

public final class LlmSafeLogSanitizer {

    public static final int MAX_EXCEPTION_TEXT_LENGTH = 240;
    public static final int MAX_AUDIT_TEXT_LENGTH = 512;
    public static final int MAX_RAW_RESPONSE_AUDIT_LENGTH = 2_048;

    private static final String REDACTED = "[REDACTED]";
    private static final Pattern AUTHORIZATION_HEADER = Pattern.compile("(?i)(authorization\\s*[:=]\\s*bearer\\s+)[^\\s,;]+");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{12,}");
    private static final Pattern JWT = Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern OPENAI_STYLE_KEY = Pattern.compile("\\bsk-[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern NAMED_SECRET = Pattern.compile(
            "(?i)((api[-_ ]?key|access[-_ ]?token|refresh[-_ ]?token|token|secret|client[-_ ]?secret|password|passwd|pwd|cookie|set-cookie|dsn)\\s*[:=]\\s*)[^\\s,;]+");
    private static final Pattern URL_QUERY_SECRET = Pattern.compile(
            "(?i)([?&](api[-_]?key|access[-_]?token|token|secret|password|client[-_]?secret)=)[^&#\\s]+");
    private static final Pattern PEM_BLOCK = Pattern.compile(
            "-----BEGIN [A-Z0-9 ]+-----[\\s\\S]*?-----END [A-Z0-9 ]+-----",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL_LINES = Pattern.compile("[\\r\\n\\u2028\\u2029]+");

    private LlmSafeLogSanitizer() {
    }

    public static String sanitizeForException(String value) {
        return truncate(singleLine(redactSecrets(value)), MAX_EXCEPTION_TEXT_LENGTH);
    }

    public static String sanitizeForAudit(String value) {
        return truncate(singleLine(redactSecrets(value)), MAX_AUDIT_TEXT_LENGTH);
    }

    public static String sanitizeRawResponseForAudit(String value) {
        return truncate(redactSecrets(value), MAX_RAW_RESPONSE_AUDIT_LENGTH);
    }

    public static String redactSecrets(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String sanitized = AUTHORIZATION_HEADER.matcher(value).replaceAll("$1" + REDACTED);
        sanitized = BEARER_TOKEN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = JWT.matcher(sanitized).replaceAll(REDACTED);
        sanitized = OPENAI_STYLE_KEY.matcher(sanitized).replaceAll(REDACTED);
        sanitized = NAMED_SECRET.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = URL_QUERY_SECRET.matcher(sanitized).replaceAll("$1" + REDACTED);
        return PEM_BLOCK.matcher(sanitized).replaceAll(REDACTED);
    }

    private static String singleLine(String value) {
        return CONTROL_LINES.matcher(value == null ? "" : value).replaceAll("\\\\n");
    }

    public static String truncate(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (maxLength < 0) {
            throw new IllegalArgumentException("maxLength must be non-negative");
        }
        if (value.length() <= maxLength) {
            return value;
        }
        if (maxLength <= 3) {
            return ".".repeat(maxLength);
        }
        return value.substring(0, maxLength - 3) + "...";
    }
}

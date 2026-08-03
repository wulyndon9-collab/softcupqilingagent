package com.cup.opsagent.planner.llm.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@ConfigurationProperties(prefix = "ops-agent.llm")
public class LlmProviderProperties {

    /**
     * Strictly accepts an absolute HTTP(S) provider root without credentials or
     * a query string.  Do not delegate this check to URI#getHost(): a number of
     * OpenAI-compatible vendor roots are standards-valid but have been observed
     * to be rejected by host extraction on constrained runtime distributions.
     */
    private static final Pattern PROVIDER_BASE_URL = Pattern.compile(
            "^(?<scheme>https?)://(?<host>localhost|\\[[0-9A-Fa-f:]+]|(?:[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?))(?:\\:(?<port>[0-9]{1,5}))?(?<path>/[^?#\\s]*)?$",
            Pattern.CASE_INSENSITIVE
    );

    private String provider = "fake";
    private String baseUrl = "";
    private String apiKey = "";
    private String model = "";
    private int connectTimeoutMs = 15_000;
    private int readTimeoutMs = 15_000;
    private double temperature = 0.0;
    private int maxOutputTokens = 1_000;
    private boolean auditRawResponse = false;
    private boolean responseFormatJsonObject = true;
    private String thinkingMode = "";

    public void validateForLlmMode() {
        requireText(baseUrl, "baseUrl");
        requireText(apiKey, "apiKey");
        requireText(model, "model");
        validateBaseUrl();
        validatePositive(connectTimeoutMs, "connectTimeoutMs");
        validatePositive(readTimeoutMs, "readTimeoutMs");
        validatePositive(maxOutputTokens, "maxOutputTokens");
        if (temperature < 0 || temperature > 2) {
            throw misconfigured("temperature must be between 0 and 2");
        }
        validateThinkingMode();
        LlmProviderProfiles.resolve(provider).validate(this);
    }

    public String normalizedThinkingMode() {
        return thinkingMode == null ? "" : thinkingMode.trim().toLowerCase(Locale.ROOT);
    }

    private void validateThinkingMode() {
        String normalized = normalizedThinkingMode();
        if (!normalized.isEmpty() && !normalized.equals("enabled") && !normalized.equals("disabled")) {
            throw misconfigured("thinkingMode must be enabled, disabled, or empty");
        }
    }

    public String safeBaseUrlHost() {
        Matcher matcher = providerBaseUrlMatcher();
        if (matcher == null) {
            return "";
        }
        String host = matcher.group("host");
        return host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1)
                : host;
    }

    private void requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw misconfigured("missing required LLM provider config: " + fieldName);
        }
    }

    private void validateBaseUrl() {
        String value = baseUrl.trim();
        if (value.contains("?") || value.matches("^[A-Za-z][A-Za-z0-9+.-]*://[^/]*@.*")) {
            throw misconfigured("LLM provider baseUrl must not contain userinfo or query");
        }
        Matcher matcher = providerBaseUrlMatcher();
        if (matcher == null) {
            throw misconfigured("invalid LLM provider baseUrl");
        }
        String scheme = matcher.group("scheme").toLowerCase(Locale.ROOT);
        String host = safeBaseUrlHost().toLowerCase(Locale.ROOT);
        String port = matcher.group("port");
        if (port != null && Integer.parseInt(port) > 65535) {
            throw misconfigured("invalid LLM provider baseUrl");
        }
        if (!scheme.equals("https") && !(scheme.equals("http") && isLocalhost(host))) {
            throw misconfigured("LLM provider baseUrl must use https, except localhost test endpoints");
        }
    }

    private Matcher providerBaseUrlMatcher() {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        Matcher matcher = PROVIDER_BASE_URL.matcher(baseUrl.trim());
        return matcher.matches() ? matcher : null;
    }

    private boolean isLocalhost(String host) {
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1");
    }

    private void validatePositive(int value, String fieldName) {
        if (value <= 0) {
            throw misconfigured(fieldName + " must be positive");
        }
    }

    private LlmProviderException misconfigured(String message) {
        return new LlmProviderException(LlmProviderErrorCode.LLM_PROVIDER_MISCONFIGURED, message);
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(int maxOutputTokens) {
        this.maxOutputTokens = maxOutputTokens;
    }

    public boolean isAuditRawResponse() {
        return auditRawResponse;
    }

    public void setAuditRawResponse(boolean auditRawResponse) {
        this.auditRawResponse = auditRawResponse;
    }

    public boolean isResponseFormatJsonObject() {
        return responseFormatJsonObject;
    }

    public void setResponseFormatJsonObject(boolean responseFormatJsonObject) {
        this.responseFormatJsonObject = responseFormatJsonObject;
    }

    public String getThinkingMode() {
        return thinkingMode;
    }

    public void setThinkingMode(String thinkingMode) {
        this.thinkingMode = thinkingMode;
    }
}

package com.cup.opsagent.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Set;

@Component
@ConfigurationProperties(prefix = "ops-agent.mcp")
public class McpProperties {
    private String audience = "safeops-mcp";
    private String endpoint = "/mcp";
    private int maxRequestBytes = 1_048_576;
    private int maxResponseBytes = 262_144;
    private int maxSessions = 1_000;
    private int maxConcurrentRequestsPerSession = 4;
    private Duration requestTimeout = Duration.ofSeconds(20);
    private Duration sessionIdleTimeout = Duration.ofMinutes(15);
    private Duration sessionAbsoluteTimeout = Duration.ofHours(8);
    private boolean stdioParentWatchEnabled;
    private Duration stdioParentCheckInterval = Duration.ofSeconds(1);
    private Set<String> allowedHosts = new LinkedHashSet<>(Set.of("localhost:*", "127.0.0.1:*"));
    private Set<String> allowedOrigins = new LinkedHashSet<>();

    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public int getMaxRequestBytes() { return maxRequestBytes; }
    public void setMaxRequestBytes(int maxRequestBytes) { this.maxRequestBytes = maxRequestBytes; }
    public int getMaxResponseBytes() { return maxResponseBytes; }
    public void setMaxResponseBytes(int maxResponseBytes) { this.maxResponseBytes = maxResponseBytes; }
    public int getMaxSessions() { return maxSessions; }
    public void setMaxSessions(int maxSessions) { this.maxSessions = maxSessions; }
    public int getMaxConcurrentRequestsPerSession() { return maxConcurrentRequestsPerSession; }
    public void setMaxConcurrentRequestsPerSession(int value) { this.maxConcurrentRequestsPerSession = value; }
    public Duration getRequestTimeout() { return requestTimeout; }
    public void setRequestTimeout(Duration requestTimeout) { this.requestTimeout = requestTimeout; }
    public Duration getSessionIdleTimeout() { return sessionIdleTimeout; }
    public void setSessionIdleTimeout(Duration sessionIdleTimeout) { this.sessionIdleTimeout = sessionIdleTimeout; }
    public Duration getSessionAbsoluteTimeout() { return sessionAbsoluteTimeout; }
    public void setSessionAbsoluteTimeout(Duration sessionAbsoluteTimeout) { this.sessionAbsoluteTimeout = sessionAbsoluteTimeout; }
    public boolean isStdioParentWatchEnabled() { return stdioParentWatchEnabled; }
    public void setStdioParentWatchEnabled(boolean stdioParentWatchEnabled) {
        this.stdioParentWatchEnabled = stdioParentWatchEnabled;
    }
    public Duration getStdioParentCheckInterval() { return stdioParentCheckInterval; }
    public void setStdioParentCheckInterval(Duration stdioParentCheckInterval) {
        this.stdioParentCheckInterval = stdioParentCheckInterval;
    }
    public Set<String> getAllowedHosts() { return Set.copyOf(allowedHosts); }
    public void setAllowedHosts(Set<String> allowedHosts) { this.allowedHosts = copy(allowedHosts); }
    public Set<String> getAllowedOrigins() { return Set.copyOf(allowedOrigins); }
    public void setAllowedOrigins(Set<String> allowedOrigins) { this.allowedOrigins = copy(allowedOrigins); }

    public void validate() {
        if (audience == null || !audience.matches("^[A-Za-z0-9._:-]{3,128}$")) {
            throw new IllegalStateException("ops-agent.mcp.audience is invalid");
        }
        if (endpoint == null || !endpoint.matches("^/[A-Za-z0-9/_-]{1,127}$")
                || endpoint.contains("..") || endpoint.contains("//")) {
            throw new IllegalStateException("ops-agent.mcp.endpoint is invalid");
        }
        if (maxRequestBytes < 1_024 || maxRequestBytes > 4_194_304
                || maxResponseBytes < 1_024 || maxResponseBytes > 1_048_576) {
            throw new IllegalStateException("MCP request/response byte limits are invalid");
        }
        if (maxSessions < 1 || maxSessions > 100_000
                || maxConcurrentRequestsPerSession < 1 || maxConcurrentRequestsPerSession > 64) {
            throw new IllegalStateException("MCP session limits are invalid");
        }
        if (requestTimeout == null || requestTimeout.isNegative() || requestTimeout.isZero()
                || requestTimeout.compareTo(Duration.ofMinutes(1)) > 0
                || sessionIdleTimeout == null || sessionIdleTimeout.isNegative() || sessionIdleTimeout.isZero()
                || sessionIdleTimeout.compareTo(Duration.ofHours(8)) > 0
                || sessionAbsoluteTimeout == null || sessionAbsoluteTimeout.compareTo(sessionIdleTimeout) < 0
                || sessionAbsoluteTimeout.compareTo(Duration.ofHours(24)) > 0
                || stdioParentCheckInterval == null || stdioParentCheckInterval.isNegative()
                || stdioParentCheckInterval.isZero()
                || stdioParentCheckInterval.compareTo(Duration.ofSeconds(10)) > 0) {
            throw new IllegalStateException("MCP timeout configuration is invalid");
        }
        if (allowedHosts.isEmpty() || allowedHosts.stream().anyMatch(this::invalidHost)) {
            throw new IllegalStateException("ops-agent.mcp.allowed-hosts contains an invalid host pattern");
        }
        if (allowedOrigins.stream().anyMatch(this::invalidOrigin)) {
            throw new IllegalStateException("ops-agent.mcp.allowed-origins contains an invalid origin");
        }
    }

    private boolean invalidHost(String value) {
        if (value == null || !value.matches("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?(?::(?:\\*|[0-9]{1,5}))?$")) {
            return true;
        }
        int separator = value.lastIndexOf(':');
        if (separator < 0 || value.endsWith(":*")) {
            return false;
        }
        try {
            int port = Integer.parseInt(value.substring(separator + 1));
            return port < 1 || port > 65_535;
        } catch (NumberFormatException exception) {
            return true;
        }
    }

    private boolean invalidOrigin(String value) {
        try {
            URI origin = URI.create(value == null ? "" : value);
            return !("https".equalsIgnoreCase(origin.getScheme()) || "http".equalsIgnoreCase(origin.getScheme()))
                    || origin.getHost() == null || origin.getUserInfo() != null
                    || (origin.getPath() != null && !origin.getPath().isEmpty())
                    || origin.getQuery() != null || origin.getFragment() != null;
        } catch (IllegalArgumentException exception) {
            return true;
        }
    }

    private Set<String> copy(Set<String> values) {
        return values == null ? new LinkedHashSet<>() : new LinkedHashSet<>(values);
    }
}

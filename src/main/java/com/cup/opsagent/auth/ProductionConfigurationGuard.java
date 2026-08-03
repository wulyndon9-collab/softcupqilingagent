package com.cup.opsagent.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

@Component
@Profile("prod")
public class ProductionConfigurationGuard {

    private final Environment environment;
    private final SafeOpsAuthProperties authProperties;

    public ProductionConfigurationGuard(Environment environment, SafeOpsAuthProperties authProperties) {
        this.environment = environment;
        this.authProperties = authProperties;
    }

    @PostConstruct
    void validate() {
        Set<String> profiles = Set.copyOf(Arrays.asList(environment.getActiveProfiles()));
        require(profiles.contains("jwt-auth"), "prod profile requires jwt-auth");
        require(profiles.contains("postgres"), "prod profile requires postgres");
        require(!profiles.contains("demo"), "prod profile must not enable demo authentication");
        require(!profiles.contains("mcp-stdio"), "prod profile must not enable MCP stdio transport");
        require(!"root".equalsIgnoreCase(environment.getProperty("user.name", "")),
                "prod process must not run as root");

        String issuer = environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri", "").trim();
        require(!issuer.isBlank(), "prod JWT issuer-uri must not be blank");
        URI issuerUri;
        try {
            issuerUri = URI.create(issuer);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("prod JWT issuer-uri must be a valid HTTPS URI", exception);
        }
        require("https".equalsIgnoreCase(issuerUri.getScheme()) && issuerUri.getHost() != null,
                "prod JWT issuer-uri must use HTTPS");
        require(!authProperties.getAudiences().isEmpty(), "prod JWT audience must not be blank");
        if (profiles.contains("mcp-http")) {
            String mcpAudience = environment.getProperty("ops-agent.mcp.audience", "safeops-mcp").trim();
            require(authProperties.getAudiences().contains(mcpAudience),
                    "prod MCP audience must be included in the verified JWT audiences");
            String allowedHosts = environment.getProperty("ops-agent.mcp.allowed-hosts", "").trim();
            require(!allowedHosts.isBlank(), "prod MCP allowed hosts must not be blank");
            boolean hasNonLoopbackHost = Arrays.stream(allowedHosts.split(","))
                    .map(String::trim)
                    .anyMatch(host -> !host.matches("(?i)^(localhost|127\\.0\\.0\\.1)(?::(?:\\*|[0-9]+))?$"));
            require(hasNonLoopbackHost, "prod MCP allowed hosts must include an explicit non-loopback host");
        }

        String datasourceUrl = environment.getProperty("spring.datasource.url", "").toLowerCase(Locale.ROOT);
        require(datasourceUrl.startsWith("jdbc:postgresql:"), "prod datasource must be PostgreSQL");
        require(!environment.getProperty("spring.datasource.username", "").isBlank(),
                "prod datasource username must not be blank");
        String datasourcePassword = environment.getProperty("spring.datasource.password", "");
        require(datasourcePassword.length() >= 12, "prod datasource password must contain at least 12 characters");
        require(!"safeops".equalsIgnoreCase(datasourcePassword), "prod datasource must not use the demo password");
        int statementTimeout = positiveInt("spring.jdbc.template.query-timeout", "prod statement timeout");
        int lockTimeout = positiveInt("safeops.db.lock-timeout-ms", "prod lock timeout");
        require(lockTimeout <= statementTimeout * 1_000L,
                "prod lock timeout must not exceed statement timeout");
        require("distributed".equalsIgnoreCase(environment.getProperty("ops-agent.rate-limit.mode", "")),
                "prod requires a distributed rate limiter adapter");
        require("remote".equalsIgnoreCase(environment.getProperty("ops-agent.execution.backend", "")),
                "prod requires a remote execution backend for privileged actions");
        String llmProvider = environment.getProperty("ops-agent.llm.provider", "fake");
        require(!"fake".equalsIgnoreCase(llmProvider), "prod must not use the fake LLM provider");
        if (!"disabled".equalsIgnoreCase(llmProvider)) {
            require(!environment.getProperty("ops-agent.llm.api-key", "").isBlank(),
                    "prod LLM API key must not be blank when an LLM provider is enabled");
        }
        String auditKeyProvider = environment.getProperty("ops-agent.audit.key-provider", "local").trim();
        require(Set.of("file", "external").contains(auditKeyProvider.toLowerCase(Locale.ROOT)),
                "prod audit key provider must be file or external");
        if ("file".equalsIgnoreCase(auditKeyProvider)) {
            require(!environment.getProperty("ops-agent.audit.current-key-id", "").isBlank(),
                    "prod current audit key id must not be blank");
            String keyDirectory = environment.getProperty("ops-agent.audit.key-directory", "").trim();
            require(!keyDirectory.isBlank(), "prod audit key directory must not be blank");
            require(java.nio.file.Path.of(keyDirectory).isAbsolute(),
                    "prod audit key directory must be absolute");
        }
        require("external".equalsIgnoreCase(environment.getProperty("ops-agent.audit.anchor.mode", "local")),
                "prod requires an external immutable audit anchor publisher");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private int positiveInt(String property, String label) {
        String value = environment.getProperty(property, "").trim();
        try {
            int parsed = Integer.parseInt(value);
            require(parsed > 0, label + " must be positive");
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalStateException(label + " must be a positive integer", exception);
        }
    }
}

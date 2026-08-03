package com.cup.opsagent.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionConfigurationGuardTest {

    @Test
    void acceptsOnlyExplicitHardenedProductionConfiguration() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment environment = baseEnvironment();

        assertThatCode(() -> new ProductionConfigurationGuard(environment, properties).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsProductionWithoutJwtProfileAudienceOrHttpsIssuer() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        MockEnvironment missingJwt = baseEnvironment();
        missingJwt.setActiveProfiles("prod", "postgres");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(missingJwt, properties).validate())
                .hasMessageContaining("jwt-auth");

        MockEnvironment httpIssuer = baseEnvironment();
        properties.setAudiences(Set.of("safeops-api"));
        httpIssuer.setProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri", "http://idp.example.test");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(httpIssuer, properties).validate())
                .hasMessageContaining("HTTPS");

        MockEnvironment missingAudience = baseEnvironment();
        assertThatThrownBy(() -> new ProductionConfigurationGuard(missingAudience, new SafeOpsAuthProperties()).validate())
                .hasMessageContaining("audience");
    }

    @Test
    void rejectsH2AndFakeLlmInProduction() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment h2 = baseEnvironment();
        h2.setProperty("spring.datasource.url", "jdbc:h2:mem:unsafe");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(h2, properties).validate())
                .hasMessageContaining("PostgreSQL");

        MockEnvironment fake = baseEnvironment();
        fake.setProperty("ops-agent.llm.provider", "fake");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(fake, properties).validate())
                .hasMessageContaining("fake LLM");
    }

    @Test
    void rejectsBlankOrDemoDatabaseCredentialsInProduction() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment blank = baseEnvironment();
        blank.setProperty("spring.datasource.password", "");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(blank, properties).validate())
                .hasMessageContaining("password");

        MockEnvironment demo = baseEnvironment();
        demo.setProperty("spring.datasource.password", "safeops");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(demo, properties).validate())
                .hasMessageContaining("password");
    }

    @Test
    void rejectsMissingTimeoutsAndSingleReplicaRateLimiterInProduction() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment missingTimeout = baseEnvironment();
        missingTimeout.setProperty("safeops.db.lock-timeout-ms", "0");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(missingTimeout, properties).validate())
                .hasMessageContaining("lock timeout");

        MockEnvironment localLimiter = baseEnvironment();
        localLimiter.setProperty("ops-agent.rate-limit.mode", "in-memory");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(localLimiter, properties).validate())
                .hasMessageContaining("distributed rate limiter");
    }

    @Test
    void rejectsLocalAuditKeysButAllowsExternalProviderContract() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment local = baseEnvironment();
        local.setProperty("ops-agent.audit.key-provider", "local");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(local, properties).validate())
                .hasMessageContaining("audit key provider");

        MockEnvironment external = baseEnvironment();
        external.setProperty("ops-agent.audit.key-provider", "external");
        assertThatCode(() -> new ProductionConfigurationGuard(external, properties).validate())
                .doesNotThrowAnyException();

        MockEnvironment localAnchor = baseEnvironment();
        localAnchor.setProperty("ops-agent.audit.anchor.mode", "local");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(localAnchor, properties).validate())
                .hasMessageContaining("external immutable audit anchor");
    }

    @Test
    void rejectsStdioRootAndLocalExecutionButAcceptsHardenedMcpHttp() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api", "safeops-mcp"));

        MockEnvironment stdio = baseEnvironment();
        stdio.setActiveProfiles("prod", "jwt-auth", "postgres", "mcp-stdio");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(stdio, properties).validate())
                .hasMessageContaining("stdio");

        MockEnvironment root = baseEnvironment();
        root.setProperty("user.name", "root");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(root, properties).validate())
                .hasMessageContaining("root");

        MockEnvironment localExecution = baseEnvironment();
        localExecution.setProperty("ops-agent.execution.backend", "local");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(localExecution, properties).validate())
                .hasMessageContaining("remote execution backend");

        MockEnvironment mcp = baseEnvironment();
        mcp.setActiveProfiles("prod", "jwt-auth", "postgres", "mcp-http");
        mcp.setProperty("ops-agent.mcp.audience", "safeops-mcp");
        mcp.setProperty("ops-agent.mcp.allowed-hosts", "mcp.ops.example.test:443");
        assertThatCode(() -> new ProductionConfigurationGuard(mcp, properties).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsMcpAudienceMismatchAndLoopbackOnlyHostAllowlist() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        MockEnvironment mismatch = baseEnvironment();
        mismatch.setActiveProfiles("prod", "jwt-auth", "postgres", "mcp-http");
        mismatch.setProperty("ops-agent.mcp.audience", "safeops-mcp");
        mismatch.setProperty("ops-agent.mcp.allowed-hosts", "mcp.ops.example.test:443");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(mismatch, properties).validate())
                .hasMessageContaining("MCP audience");

        properties.setAudiences(Set.of("safeops-api", "safeops-mcp"));
        MockEnvironment loopback = baseEnvironment();
        loopback.setActiveProfiles("prod", "jwt-auth", "postgres", "mcp-http");
        loopback.setProperty("ops-agent.mcp.audience", "safeops-mcp");
        loopback.setProperty("ops-agent.mcp.allowed-hosts", "localhost:*,127.0.0.1:8088");
        assertThatThrownBy(() -> new ProductionConfigurationGuard(loopback, properties).validate())
                .hasMessageContaining("non-loopback");
    }

    private MockEnvironment baseEnvironment() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod", "jwt-auth", "postgres");
        environment.setProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri", "https://idp.example.test");
        environment.setProperty("spring.datasource.url", "jdbc:postgresql://db/safeops");
        environment.setProperty("spring.datasource.username", "safeops_app");
        environment.setProperty("spring.datasource.password", "test-placeholder-db-password");
        environment.setProperty("spring.jdbc.template.query-timeout", "15");
        environment.setProperty("safeops.db.lock-timeout-ms", "5000");
        environment.setProperty("ops-agent.rate-limit.mode", "distributed");
        environment.setProperty("ops-agent.execution.backend", "remote");
        environment.setProperty("user.name", "safeops");
        environment.setProperty("ops-agent.llm.provider", "openai");
        environment.setProperty("ops-agent.llm.api-key", "test-placeholder-not-a-secret");
        environment.setProperty("ops-agent.audit.key-provider", "file");
        environment.setProperty("ops-agent.audit.current-key-id", "test-key-v1");
        environment.setProperty("ops-agent.audit.key-directory", "C:\\safeops-test-audit-keys");
        environment.setProperty("ops-agent.audit.anchor.mode", "external");
        return environment;
    }
}

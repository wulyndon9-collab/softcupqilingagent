package com.cup.opsagent.mcp;

import com.cup.opsagent.auth.ActorResolver;
import com.cup.opsagent.auth.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpIdentityResolverTest {

    private final McpProperties properties = new McpProperties();
    private final McpIdentityResolver resolver = new McpIdentityResolver(new ActorResolver(), properties);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldUseOnlyVerifiedJwtClaimsAndExactMcpAudience() {
        authenticate(jwt("safeops-mcp", "jwt-actor",
                "safeops.tools.read safeops.tools.call"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Actor-Id", "spoofed-actor");

        McpIdentity identity = resolver.resolve(request);

        assertThat(identity.actor().actorId()).isEqualTo("jwt-actor");
        assertThat(identity.actor().roles()).containsExactly(Role.OPERATOR);
        assertThat(identity.scopes()).containsExactlyInAnyOrder("safeops.tools.read", "safeops.tools.call");
        assertThat(identity.transport()).isEqualTo("streamable-http");
    }

    @Test
    void shouldRejectWrongAudienceEvenWhenSpringAuthenticationExists() {
        authenticate(jwt("safeops-api", "jwt-actor", "safeops.tools.read"));

        assertThatThrownBy(() -> resolver.resolve(new MockHttpServletRequest()))
                .isInstanceOf(McpAccessDeniedException.class)
                .hasMessage("MCP JWT audience is invalid");
    }

    @Test
    void shouldRejectNonJwtAuthentication() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> resolver.resolve(new MockHttpServletRequest()))
                .isInstanceOf(McpAccessDeniedException.class)
                .hasMessage("verified MCP JWT is required");
    }

    private Jwt jwt(String audience, String actor, String scope) {
        Instant now = Instant.parse("2026-07-14T00:00:00Z");
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(actor)
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim("actor_id", actor)
                .claim("actor_type", "AGENT")
                .claim("roles", List.of("OPERATOR"))
                .claim("scope", scope)
                .build();
    }

    private void authenticate(Jwt jwt) {
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(), jwt.getSubject()));
    }
}

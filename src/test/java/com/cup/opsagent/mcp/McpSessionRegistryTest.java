package com.cup.opsagent.mcp;

import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.ActorType;
import com.cup.opsagent.auth.Role;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpSessionRegistryTest {

    @Test
    void shouldBindSessionToActorScopesAndTransport() {
        McpProperties properties = properties();
        McpSessionRegistry registry = new McpSessionRegistry(properties);
        McpIdentity original = identity("actor-a", Set.of("scope-a"), "streamable-http");
        registry.bindOrValidate("session-123", original);

        registry.bindOrValidate("session-123", original);
        assertThat(registry.size()).isEqualTo(1);
        assertThatThrownBy(() -> registry.bindOrValidate("session-123",
                identity("actor-b", Set.of("scope-a"), "streamable-http")))
                .isInstanceOf(McpAccessDeniedException.class).hasMessage("MCP session is unavailable");
        assertThatThrownBy(() -> registry.bindOrValidate("session-123",
                identity("actor-a", Set.of("scope-b"), "streamable-http")))
                .isInstanceOf(McpAccessDeniedException.class).hasMessage("MCP session is unavailable");
    }

    @Test
    void shouldExpireIdleSessionAndReturnGenericFailure() {
        McpProperties properties = properties();
        MutableClock clock = new MutableClock(Instant.parse("2026-07-14T00:00:00Z"));
        McpSessionRegistry registry = new McpSessionRegistry(properties, clock);
        McpIdentity identity = identity("actor-a", Set.of("scope-a"), "stdio");
        registry.bindOrValidate("session-123", identity);

        clock.now = clock.now.plus(Duration.ofMinutes(3));

        assertThatThrownBy(() -> registry.bindOrValidate("session-123", identity))
                .isInstanceOf(McpAccessDeniedException.class).hasMessage("MCP session is unavailable");
        assertThat(registry.size()).isZero();
    }

    private McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setSessionIdleTimeout(Duration.ofMinutes(2));
        properties.setSessionAbsoluteTimeout(Duration.ofHours(1));
        properties.setMaxConcurrentRequestsPerSession(1);
        return properties;
    }

    private McpIdentity identity(String actor, Set<String> scopes, String transport) {
        return new McpIdentity(new Actor(actor, ActorType.AGENT, Set.of(), Set.of(Role.OPERATOR)),
                scopes, transport, "request-1");
    }

    private static final class MutableClock extends Clock {
        private Instant now;
        private MutableClock(Instant now) { this.now = now; }
        public ZoneId getZone() { return ZoneId.of("UTC"); }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}

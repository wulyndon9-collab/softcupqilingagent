package com.cup.opsagent.mcp;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpPropertiesTest {

    @Test
    void acceptsBoundedExplicitTransportConfiguration() {
        McpProperties properties = new McpProperties();
        properties.setAllowedHosts(Set.of("mcp.ops.example.test:443"));
        properties.setAllowedOrigins(Set.of("https://console.example.test"));

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsMalformedHostOriginEndpointAndUnboundedTimeouts() {
        McpProperties badHost = new McpProperties();
        badHost.setAllowedHosts(Set.of("localhost:*\r\nX-Injected: yes"));
        assertThatThrownBy(badHost::validate).hasMessageContaining("allowed-hosts");

        McpProperties badOrigin = new McpProperties();
        badOrigin.setAllowedOrigins(Set.of("https://user:secret@example.test/path"));
        assertThatThrownBy(badOrigin::validate).hasMessageContaining("allowed-origins");

        McpProperties badEndpoint = new McpProperties();
        badEndpoint.setEndpoint("/mcp//admin");
        assertThatThrownBy(badEndpoint::validate).hasMessageContaining("endpoint");

        McpProperties unbounded = new McpProperties();
        unbounded.setSessionIdleTimeout(Duration.ofHours(9));
        unbounded.setSessionAbsoluteTimeout(Duration.ofHours(25));
        assertThatThrownBy(unbounded::validate).hasMessageContaining("timeout");

        McpProperties slowParentWatch = new McpProperties();
        slowParentWatch.setStdioParentCheckInterval(Duration.ofSeconds(11));
        assertThatThrownBy(slowParentWatch::validate).hasMessageContaining("timeout");
    }
}

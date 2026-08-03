package com.cup.opsagent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpServerSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.UUID;

@Configuration
@Profile("mcp-stdio")
public class McpStdioServerConfiguration {

    @Bean
    McpJsonMapper stdioMcpJsonMapper(ObjectMapper objectMapper) {
        return new JacksonMcpJsonMapper(objectMapper);
    }

    @Bean(destroyMethod = "")
    StdioServerTransportProvider mcpStdioTransport(
            McpJsonMapper jsonMapper,
            McpProperties properties,
            McpServerProtocolFactory protocol,
            McpProtocolAdapter adapter
    ) {
        properties.validate();
        StdioServerTransportProvider transport = new StdioServerTransportProvider(jsonMapper);
        transport.setSessionFactory(serverTransport -> {
            String sessionId = UUID.randomUUID().toString();
            return new McpServerSession(
                    sessionId, properties.getRequestTimeout(), serverTransport, protocol::initialize,
                    protocol.requestHandlers(), protocol.notificationHandlers(),
                    () -> adapter.closed(sessionId));
        });
        return transport;
    }
}

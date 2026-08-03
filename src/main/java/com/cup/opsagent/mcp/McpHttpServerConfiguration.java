package com.cup.opsagent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.DefaultMcpStreamableServerSessionFactory;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("mcp-http")
public class McpHttpServerConfiguration {

    @Bean
    McpJsonMapper mcpJsonMapper(ObjectMapper objectMapper) {
        return new JacksonMcpJsonMapper(objectMapper);
    }

    @Bean
    HttpServletStreamableServerTransportProvider mcpHttpTransport(
            McpJsonMapper jsonMapper,
            McpProperties properties,
            McpIdentityResolver identityResolver,
            McpServerProtocolFactory protocol,
            McpProtocolAdapter adapter
    ) {
        properties.validate();
        DefaultServerTransportSecurityValidator security = DefaultServerTransportSecurityValidator.builder()
                .allowedHosts(properties.getAllowedHosts().stream().sorted().toList())
                .allowedOrigins(properties.getAllowedOrigins().stream().sorted().toList())
                .build();
        HttpServletStreamableServerTransportProvider transport =
                HttpServletStreamableServerTransportProvider.builder()
                        .jsonMapper(jsonMapper)
                        .mcpEndpoint(properties.getEndpoint())
                        .disallowDelete(false)
                        .keepAliveInterval(java.time.Duration.ofSeconds(30))
                        .securityValidator(security)
                        .contextExtractor(request -> {
                            Object verified = request.getAttribute(McpSessionRequestFilter.VERIFIED_IDENTITY_ATTRIBUTE);
                            McpIdentity identity = verified instanceof McpIdentity result
                                    ? result : identityResolver.resolve(request);
                            return McpTransportContexts.create(identity);
                        })
                        .build();
        transport.setSessionFactory(new DefaultMcpStreamableServerSessionFactory(
                properties.getRequestTimeout(), protocol::initialize,
                protocol.requestHandlers(), protocol.notificationHandlers(), adapter::closed));
        return transport;
    }

    @Bean
    ServletRegistrationBean<HttpServletStreamableServerTransportProvider> mcpServlet(
            HttpServletStreamableServerTransportProvider transport,
            McpProperties properties
    ) {
        ServletRegistrationBean<HttpServletStreamableServerTransportProvider> registration =
                new ServletRegistrationBean<>(transport, properties.getEndpoint(), properties.getEndpoint() + "/*");
        registration.setName("safeopsMcpStreamableHttp");
        registration.setLoadOnStartup(1);
        registration.setAsyncSupported(true);
        return registration;
    }
}

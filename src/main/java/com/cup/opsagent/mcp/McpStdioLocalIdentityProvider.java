package com.cup.opsagent.mcp;

import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.ActorType;
import com.cup.opsagent.auth.Role;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
@Profile("mcp-stdio")
public class McpStdioLocalIdentityProvider implements McpLocalIdentityProvider {
    private final McpIdentity identity = new McpIdentity(
            new Actor("local-mcp-stdio", ActorType.AGENT, Set.of(), Set.of(Role.OPERATOR)),
            Set.of(McpToolApplicationService.TOOLS_READ_SCOPE, McpToolApplicationService.TOOLS_CALL_SCOPE,
                    McpResourceApplicationService.RESOURCES_READ_SCOPE),
            "stdio", "stdio-local");

    @Override
    public McpIdentity identity() {
        return identity;
    }
}

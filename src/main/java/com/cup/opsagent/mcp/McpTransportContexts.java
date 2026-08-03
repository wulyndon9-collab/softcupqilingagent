package com.cup.opsagent.mcp;

import io.modelcontextprotocol.common.McpTransportContext;

import java.util.Map;

final class McpTransportContexts {
    static final String IDENTITY = "safeops.identity";

    private McpTransportContexts() {
    }

    static McpTransportContext create(McpIdentity identity) {
        return McpTransportContext.create(Map.of(IDENTITY, identity));
    }

    static McpIdentity identity(McpTransportContext context) {
        Object identity = context == null ? null : context.get(IDENTITY);
        if (!(identity instanceof McpIdentity result)) {
            throw new McpAccessDeniedException("verified MCP identity context is missing");
        }
        return result;
    }

    static McpIdentity identityOrNull(McpTransportContext context) {
        Object identity = context == null ? null : context.get(IDENTITY);
        return identity instanceof McpIdentity result ? result : null;
    }
}

package com.cup.opsagent.mcp;

import com.cup.opsagent.auth.Actor;

import java.util.Set;

public record McpIdentity(
        Actor actor,
        Set<String> scopes,
        String transport,
        String requestId
) {
    public McpIdentity {
        if (actor == null) {
            throw new IllegalArgumentException("actor is required");
        }
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        transport = transport == null ? "unknown" : transport;
        requestId = requestId == null ? "" : requestId;
    }

    public boolean hasScope(String scope) {
        return scopes.contains(scope);
    }
}

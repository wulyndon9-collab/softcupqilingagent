package com.cup.opsagent.mcp;

import com.cup.opsagent.api.RequestCorrelationFilter;
import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.ActorResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Component
public class McpIdentityResolver {

    private final ActorResolver actorResolver;
    private final McpProperties properties;

    public McpIdentityResolver(ActorResolver actorResolver, McpProperties properties) {
        this.actorResolver = actorResolver;
        this.properties = properties;
    }

    public McpIdentity resolve(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !authentication.isAuthenticated()) {
            throw new McpAccessDeniedException("verified MCP JWT is required");
        }
        Map<String, Object> claims = token.getToken().getClaims();
        if (!audiences(claims.get("aud")).contains(properties.getAudience())) {
            throw new McpAccessDeniedException("MCP JWT audience is invalid");
        }
        Actor actor = actorResolver.resolveFromClaims(claims);
        String requestId = RequestCorrelationFilter.current(request);
        return new McpIdentity(actor, scopes(claims), "streamable-http", requestId);
    }

    private Set<String> audiences(Object claim) {
        if (claim instanceof String value) {
            return Set.of(value);
        }
        if (claim instanceof Collection<?> values) {
            return values.stream().filter(String.class::isInstance).map(String.class::cast)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        return Set.of();
    }

    private Set<String> scopes(Map<String, Object> claims) {
        Set<String> scopes = new LinkedHashSet<>();
        addScopes(scopes, claims.get("scope"));
        addScopes(scopes, claims.get("scp"));
        return Set.copyOf(scopes);
    }

    private void addScopes(Set<String> scopes, Object claim) {
        if (claim instanceof String value) {
            Arrays.stream(value.trim().split("[ ,]+"))
                    .filter(scope -> scope.matches("^[A-Za-z0-9._:-]{1,128}$"))
                    .forEach(scopes::add);
        } else if (claim instanceof Collection<?> values) {
            values.stream().filter(String.class::isInstance).map(String.class::cast)
                    .filter(scope -> scope.matches("^[A-Za-z0-9._:-]{1,128}$"))
                    .forEach(scopes::add);
        }
    }
}

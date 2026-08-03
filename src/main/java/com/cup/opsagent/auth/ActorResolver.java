package com.cup.opsagent.auth;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class ActorResolver {

    public static final String ACTOR_ID_HEADER = "X-Actor-Id";
    public static final String ACTOR_TYPE_HEADER = "X-Actor-Type";
    public static final String ACTOR_ROLES_HEADER = "X-Actor-Roles";
    public static final String ACTOR_PERMISSIONS_HEADER = "X-Actor-Permissions";
    private final SafeOpsAuthProperties authProperties;

    public ActorResolver() {
        this(new SafeOpsAuthProperties());
    }

    @Autowired
    public ActorResolver(SafeOpsAuthProperties authProperties) {
        this.authProperties = authProperties == null ? new SafeOpsAuthProperties() : authProperties;
    }

    public Actor resolve(String actorId, Set<String> roleNames) {
        return resolve(actorId, null, roleNames, Set.of());
    }

    public Actor resolve(String actorId, String actorTypeName, Set<String> roleNames, Set<String> permissionNames) {
        return resolve(actorId, actorTypeName, roleNames, permissionNames, true);
    }

    private Actor resolve(
            String actorId,
            String actorTypeName,
            Set<String> roleNames,
            Set<String> permissionNames,
            boolean demoRoleDefault
    ) {
        Set<Role> roles = roleNames == null || roleNames.isEmpty()
                ? (demoRoleDefault ? Set.of(authProperties.getLocalDefaultRole()) : Set.of())
                : roleNames.stream().map(this::parseRole).collect(Collectors.toUnmodifiableSet());
        Set<Permission> permissions = permissionNames == null || permissionNames.isEmpty()
                ? Set.of()
                : permissionNames.stream().map(this::parsePermission).collect(Collectors.toUnmodifiableSet());
        return new Actor(actorId, parseActorType(actorTypeName), permissions, roles);
    }

    public Actor resolveFromHeaders(String actorIdHeader, String rolesHeader) {
        return resolveFromHeaders(actorIdHeader, null, rolesHeader, null);
    }

    public Actor resolveFromHeaders(String actorIdHeader, String actorTypeHeader, String rolesHeader, String permissionsHeader) {
        return resolve(actorIdHeader, actorTypeHeader, parseCsv(rolesHeader), parseCsv(permissionsHeader), true);
    }

    public Actor resolveFromClaims(Map<String, Object> claims) {
        if (claims == null || claims.isEmpty()) {
            throw new InvalidActorClaimsException("verified JWT claims are required");
        }
        try {
            String actorId = firstNonBlank(
                    claims.get(authProperties.getActorIdClaim()),
                    claims.get("preferred_username"),
                    claims.get("sub")
            );
            String actorType = optionalString(claims.get(authProperties.getActorTypeClaim()), authProperties.getActorTypeClaim());
            Set<String> roles = new java.util.LinkedHashSet<>(claimValues(
                    claims.get(authProperties.getRolesClaim()), authProperties.getRolesClaim()));
            if (authProperties.isIncludeKeycloakRealmRoles()) {
                roles.addAll(keycloakRealmRoles(claims.get("realm_access")));
            }
            Set<String> permissions = new java.util.LinkedHashSet<>(claimValues(
                    claims.get(authProperties.getPermissionsClaim()), authProperties.getPermissionsClaim()));
            if (authProperties.isIncludeScopes()) {
                permissions.addAll(scopeValues(claims.get("scope"), "scope"));
                permissions.addAll(scopeValues(claims.get("scp"), "scp"));
            }
            return resolve(actorId, actorType, roles, permissions, false);
        } catch (InvalidActorClaimsException exception) {
            throw exception;
        } catch (IllegalArgumentException exception) {
            throw new InvalidActorClaimsException("JWT identity claims contain an unknown or invalid value", exception);
        }
    }

    private Set<String> claimValues(Object claim, String claimName) {
        if (claim == null) {
            return Set.of();
        }
        if (claim instanceof Collection<?> values) {
            return values.stream()
                    .map(value -> requiredString(value, claimName))
                    .filter(value -> !value.isBlank())
                    .collect(Collectors.toUnmodifiableSet());
        }
        if (claim instanceof String value) {
            return parseCsv(value);
        }
        throw new InvalidActorClaimsException("JWT claim '" + claimName + "' must be a string or string array");
    }

    private Set<String> keycloakRealmRoles(Object realmAccess) {
        if (realmAccess == null) {
            return Set.of();
        }
        if (!(realmAccess instanceof Map<?, ?> realmMap)) {
            throw new InvalidActorClaimsException("JWT claim 'realm_access' must be an object");
        }
        return claimValues(realmMap.get("roles"), "realm_access.roles");
    }

    private Set<String> scopeValues(Object claim, String claimName) {
        if (claim == null) {
            return Set.of();
        }
        if (claim instanceof String value) {
            return Arrays.stream(value.trim().split("[ ,]+"))
                    .filter(scope -> !scope.isBlank())
                    .collect(Collectors.toUnmodifiableSet());
        }
        return claimValues(claim, claimName);
    }

    private String firstNonBlank(Object... values) {
        return Arrays.stream(values)
                .map(value -> optionalString(value, "actor identity"))
                .filter(value -> !value.isBlank())
                .findFirst()
                .orElseThrow(() -> new InvalidActorClaimsException("JWT actor identity claim is required"));
    }

    private String optionalString(Object value, String claimName) {
        return value == null ? "" : requiredString(value, claimName);
    }

    private String requiredString(Object value, String claimName) {
        if (!(value instanceof String string)) {
            throw new InvalidActorClaimsException("JWT claim '" + claimName + "' must contain only strings");
        }
        return string.trim();
    }

    private Set<String> parseCsv(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    private ActorType parseActorType(String actorTypeName) {
        if (actorTypeName == null || actorTypeName.isBlank()) {
            return ActorType.HUMAN;
        }
        return ActorType.valueOf(actorTypeName.trim().toUpperCase());
    }

    private Role parseRole(String roleName) {
        if (roleName == null || roleName.isBlank()) {
            return Role.OPERATOR;
        }
        return Role.valueOf(roleName.trim().toUpperCase());
    }

    private Permission parsePermission(String permissionName) {
        return Permission.valueOf(permissionName.trim().toUpperCase());
    }
}

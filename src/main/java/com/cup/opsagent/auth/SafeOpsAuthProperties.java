package com.cup.opsagent.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

@Component
@ConfigurationProperties(prefix = "ops-agent.auth")
public class SafeOpsAuthProperties {

    private Set<String> audiences = new LinkedHashSet<>();
    private Duration clockSkew = Duration.ofSeconds(60);
    private String actorIdClaim = "actor_id";
    private String actorTypeClaim = "actor_type";
    private String rolesClaim = "roles";
    private String permissionsClaim = "permissions";
    private boolean includeKeycloakRealmRoles = true;
    private boolean includeScopes;
    /**
     * Used only by the local/header identity path. JWT-authenticated requests
     * must carry their own verified roles and never receive this fallback.
     */
    private Role localDefaultRole = Role.ADMIN;

    public Set<String> getAudiences() {
        return Set.copyOf(audiences);
    }

    public void setAudiences(Set<String> audiences) {
        this.audiences = audiences == null ? new LinkedHashSet<>() : new LinkedHashSet<>(audiences);
    }

    public Duration getClockSkew() {
        return clockSkew;
    }

    public void setClockSkew(Duration clockSkew) {
        this.clockSkew = clockSkew == null ? Duration.ofSeconds(60) : clockSkew;
    }

    public String getActorIdClaim() {
        return actorIdClaim;
    }

    public void setActorIdClaim(String actorIdClaim) {
        this.actorIdClaim = actorIdClaim;
    }

    public String getActorTypeClaim() {
        return actorTypeClaim;
    }

    public void setActorTypeClaim(String actorTypeClaim) {
        this.actorTypeClaim = actorTypeClaim;
    }

    public String getRolesClaim() {
        return rolesClaim;
    }

    public void setRolesClaim(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    public String getPermissionsClaim() {
        return permissionsClaim;
    }

    public void setPermissionsClaim(String permissionsClaim) {
        this.permissionsClaim = permissionsClaim;
    }

    public boolean isIncludeKeycloakRealmRoles() {
        return includeKeycloakRealmRoles;
    }

    public void setIncludeKeycloakRealmRoles(boolean includeKeycloakRealmRoles) {
        this.includeKeycloakRealmRoles = includeKeycloakRealmRoles;
    }

    public boolean isIncludeScopes() {
        return includeScopes;
    }

    public void setIncludeScopes(boolean includeScopes) {
        this.includeScopes = includeScopes;
    }

    public Role getLocalDefaultRole() {
        return localDefaultRole;
    }

    public void setLocalDefaultRole(Role localDefaultRole) {
        this.localDefaultRole = localDefaultRole == null ? Role.ADMIN : localDefaultRole;
    }
}

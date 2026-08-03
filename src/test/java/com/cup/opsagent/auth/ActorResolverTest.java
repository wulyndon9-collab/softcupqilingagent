package com.cup.opsagent.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActorResolverTest {

    private final ActorResolver actorResolver = new ActorResolver();

    @Test
    void shouldResolveActorFromHeadersWithMultipleRoles() {
        Actor actor = actorResolver.resolveFromHeaders("approver-1", "HUMAN", "APPROVER, EXECUTOR", "");

        assertThat(actor.actorId()).isEqualTo("approver-1");
        assertThat(actor.actorType()).isEqualTo(ActorType.HUMAN);
        assertThat(actor.roles()).containsExactlyInAnyOrder(Role.APPROVER, Role.EXECUTOR);
        assertThat(actor.permissions()).containsExactlyInAnyOrder(
                Permission.APPROVE_MEDIUM_RISK_ACTION,
                Permission.REJECT_MEDIUM_RISK_ACTION,
                Permission.EXECUTE_APPROVED_ACTION,
                Permission.VIEW_EXECUTION,
                Permission.CANCEL_EXECUTION,
                Permission.CALL_MCP_TOOLS,
                Permission.READ_MCP_RESOURCES,
                Permission.VIEW_APPROVAL,
                Permission.VIEW_EXECUTION_OUTPUT
        );
    }

    @Test
    void shouldResolveRolesCaseInsensitively() {
        Actor actor = actorResolver.resolveFromHeaders("admin-1", "human", "admin", "");

        assertThat(actor.actorType()).isEqualTo(ActorType.HUMAN);
        assertThat(actor.roles()).containsExactly(Role.ADMIN);
    }

    @Test
    void shouldResolveDirectPermissionsWithoutRoleCoupling() {
        Actor actor = actorResolver.resolveFromHeaders(
                "custom-approver-1",
                "HUMAN",
                "OPERATOR",
                "APPROVE_MEDIUM_RISK_ACTION"
        );

        assertThat(actor.roles()).containsExactly(Role.OPERATOR);
        assertThat(actor.permissions()).containsExactlyInAnyOrder(
                Permission.APPROVE_MEDIUM_RISK_ACTION,
                Permission.READ_OS_CONTEXT,
                Permission.CALL_MCP_TOOLS,
                Permission.READ_MCP_RESOURCES);
    }

    @Test
    void shouldDefaultToConfiguredLocalAdminWhenOptionalHeadersAreBlank() {
        Actor actor = actorResolver.resolveFromHeaders("operator-1", " ", " ", " ");

        assertThat(actor.actorType()).isEqualTo(ActorType.HUMAN);
        assertThat(actor.roles()).containsExactly(Role.ADMIN);
        assertThat(actor.permissions()).contains(Permission.MANAGE_AGENT_CONFIGURATION);
    }

    @Test
    void shouldAllowLocalDefaultRoleToBeReducedByConfiguration() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setLocalDefaultRole(Role.OPERATOR);

        Actor actor = new ActorResolver(properties).resolveFromHeaders("operator-1", " ", " ", " ");

        assertThat(actor.roles()).containsExactly(Role.OPERATOR);
        assertThat(actor.permissions()).doesNotContain(Permission.MANAGE_AGENT_CONFIGURATION);
    }

    @Test
    void shouldRejectBlankActorId() {
        assertThatThrownBy(() -> actorResolver.resolveFromHeaders(" ", "HUMAN", "APPROVER", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("actorId must not be blank");
    }
}

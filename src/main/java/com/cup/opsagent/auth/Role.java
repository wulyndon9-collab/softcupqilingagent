package com.cup.opsagent.auth;

import java.util.Set;

public enum Role {
    OPERATOR(Set.of(Permission.READ_OS_CONTEXT, Permission.CALL_MCP_TOOLS, Permission.READ_MCP_RESOURCES)),
    APPROVER(Set.of(Permission.VIEW_APPROVAL, Permission.READ_MCP_RESOURCES,
            Permission.APPROVE_MEDIUM_RISK_ACTION, Permission.REJECT_MEDIUM_RISK_ACTION)),
    EXECUTOR(Set.of(Permission.CALL_MCP_TOOLS, Permission.EXECUTE_APPROVED_ACTION,
            Permission.VIEW_EXECUTION, Permission.VIEW_EXECUTION_OUTPUT, Permission.CANCEL_EXECUTION)),
    AUDITOR(Set.of(Permission.READ_MCP_RESOURCES, Permission.VIEW_EXECUTION,
            Permission.VIEW_EXECUTION_OUTPUT, Permission.VIEW_AUDIT, Permission.VERIFY_AUDIT_INTEGRITY)),
    ADMIN(Set.of(Permission.APPROVE_MEDIUM_RISK_ACTION, Permission.REJECT_MEDIUM_RISK_ACTION,
            Permission.EXECUTE_APPROVED_ACTION, Permission.VIEW_EXECUTION, Permission.CANCEL_EXECUTION,
            Permission.RECOVER_EXECUTION, Permission.VIEW_AUDIT, Permission.VERIFY_AUDIT_INTEGRITY,
            Permission.READ_OS_CONTEXT, Permission.CALL_MCP_TOOLS, Permission.READ_MCP_RESOURCES,
            Permission.VIEW_APPROVAL, Permission.VIEW_EXECUTION_OUTPUT, Permission.MANAGE_AGENT_CONFIGURATION));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = Set.copyOf(permissions);
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean hasPermission(Permission permission) {
        return permissions.contains(permission);
    }
}

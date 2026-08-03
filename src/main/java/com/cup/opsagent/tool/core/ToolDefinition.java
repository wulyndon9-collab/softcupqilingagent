package com.cup.opsagent.tool.core;

import java.util.Map;
import java.util.Set;

public record ToolDefinition(
        String name,
        String version,
        String title,
        String description,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        RiskLevel riskLevel,
        Set<PermissionRequirement> requiredPermissions,
        boolean readOnly,
        boolean destructive,
        boolean requiresApproval,
        ToolIdempotency idempotencyClass,
        Set<String> supportedOperatingSystems,
        long timeoutMs,
        int outputLimitBytes,
        String verifier,
        RollbackCapability rollbackCapability,
        boolean mcpExposed,
        boolean enabled,
        OutputSensitivity outputSensitivity
) {
    public ToolDefinition {
        inputSchema = inputSchema == null ? Map.of() : ToolSchemas.immutableMap(inputSchema);
        outputSchema = outputSchema == null ? Map.of() : ToolSchemas.immutableMap(outputSchema);
        requiredPermissions = requiredPermissions == null ? Set.of() : Set.copyOf(requiredPermissions);
        supportedOperatingSystems = supportedOperatingSystems == null ? Set.of() : Set.copyOf(supportedOperatingSystems);
        outputSensitivity = outputSensitivity == null ? OutputSensitivity.INTERNAL : outputSensitivity;
        rollbackCapability = rollbackCapability == null ? RollbackCapability.NONE : rollbackCapability;
    }

    /**
     * Compatibility constructor for the original six tools and existing tests. New plugins must use the full
     * constructor so MCP exposure remains an explicit server-side decision.
     */
    public ToolDefinition(
            String name,
            String description,
            Map<String, String> inputSchema,
            RiskLevel riskLevel,
            boolean readOnly,
            boolean requiresApproval,
            PermissionRequirement permissionRequirement,
            long timeoutMs,
            int outputLimitBytes,
            boolean enabled
    ) {
        this(
                name,
                "1.0.0",
                name,
                description,
                ToolSchemas.fromLegacy(inputSchema),
                ToolSchemas.evidenceOutputSchema(),
                riskLevel,
                permissionRequirement == null ? Set.of() : Set.of(permissionRequirement),
                readOnly,
                !readOnly,
                requiresApproval,
                readOnly ? ToolIdempotency.SAFE_RETRY : ToolIdempotency.NON_IDEMPOTENT,
                readOnly ? Set.of("linux", "windows") : Set.of("linux"),
                timeoutMs,
                outputLimitBytes,
                readOnly ? "ReadOnlyToolVerifier" : "ServiceRestartVerifier",
                RollbackCapability.NONE,
                false,
                enabled,
                OutputSensitivity.INTERNAL
        );
    }

    public PermissionRequirement permissionRequirement() {
        return requiredPermissions.stream().findFirst().orElse(PermissionRequirement.NONE);
    }

    public ToolIdempotency idempotency() {
        return idempotencyClass;
    }

    public String sideEffectClass() {
        return readOnly ? "NONE" : "HOST_STATE_CHANGE";
    }

    public boolean rollbackSupported() {
        return rollbackCapability != RollbackCapability.NONE;
    }
}

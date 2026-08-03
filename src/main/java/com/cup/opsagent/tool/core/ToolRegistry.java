package com.cup.opsagent.tool.core;

import com.cup.opsagent.verifier.ExecutionVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class ToolRegistry {

    private static final Set<String> MCP_EXPOSURE_ALLOWLIST = Set.of(
            "inspect_process",
            "inspect_network",
            "inspect_logs",
            "inspect_services",
            "inspect_resources",
            "inspect_filesystem",
            "inspect_containers",
            "inspect_security",
            "restart_service"
    );
    private static final Set<String> LEGACY_VERIFIERS = Set.of(
            "ReadOnlyToolVerifier",
            "ServiceRestartVerifier"
    );

    private final Map<String, OpsTool> tools = new LinkedHashMap<>();
    private final Set<String> verifierNames;

    @Autowired
    public ToolRegistry(List<OpsTool> discoveredTools, List<ExecutionVerifier> verifiers) {
        this.verifierNames = verifiers.stream()
                .map(ExecutionVerifier::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        registerDiscovered(discoveredTools);
    }

    public ToolRegistry(List<OpsTool> discoveredTools) {
        this.verifierNames = LEGACY_VERIFIERS;
        registerDiscovered(discoveredTools);
    }

    private void registerDiscovered(List<OpsTool> discoveredTools) {
        if (discoveredTools == null) {
            throw new IllegalArgumentException("discoveredTools must not be null");
        }
        discoveredTools.stream()
                .sorted(Comparator.comparing(tool -> tool.definition().name()))
                .forEach(this::register);
    }

    public void register(OpsTool tool) {
        if (tool == null) {
            throw new IllegalArgumentException("tool must not be null");
        }
        ToolDefinition definition = tool.definition();
        validateDefinition(definition);
        if (tools.containsKey(definition.name())) {
            throw new IllegalArgumentException("duplicate tool name: " + definition.name());
        }
        tools.put(definition.name(), tool);
    }

    public Optional<OpsTool> findTool(String toolName) {
        return Optional.ofNullable(tools.get(toolName));
    }

    public Optional<ToolDefinition> findDefinition(String toolName) {
        return findTool(toolName).map(OpsTool::definition);
    }

    public Collection<ToolDefinition> listDefinitions() {
        return tools.values().stream().map(OpsTool::definition).toList();
    }

    public List<ToolDefinition> listMcpExposedDefinitions() {
        return tools.values().stream()
                .map(OpsTool::definition)
                .filter(ToolDefinition::mcpExposed)
                .sorted(Comparator.comparing(ToolDefinition::name).thenComparing(ToolDefinition::version))
                .toList();
    }

    public boolean exists(String toolName) {
        return tools.containsKey(toolName);
    }

    @SuppressWarnings("unchecked")
    private void validateDefinition(ToolDefinition definition) {
        if (definition == null || !validName(definition.name())) {
            throw new IllegalArgumentException("tool definition name must match [a-z][a-z0-9_]{1,63}");
        }
        if (definition.version() == null || !definition.version().matches("^[0-9]+\\.[0-9]+\\.[0-9]+$")) {
            throw new IllegalArgumentException("tool version must be semantic x.y.z: " + definition.name());
        }
        if (definition.title() == null || definition.title().isBlank() || definition.description() == null
                || definition.description().isBlank()) {
            throw new IllegalArgumentException("tool title and description must not be blank: " + definition.name());
        }
        validateObjectSchema(definition.name(), "inputSchema", definition.inputSchema(), false);
        validateObjectSchema(definition.name(), "outputSchema", definition.outputSchema(), true);
        if (definition.riskLevel() == null || definition.idempotencyClass() == null) {
            throw new IllegalArgumentException("tool risk and idempotency must be declared: " + definition.name());
        }
        if (definition.requiredPermissions().isEmpty()
                || definition.requiredPermissions().contains(PermissionRequirement.NONE)) {
            throw new IllegalArgumentException("tool must declare non-NONE required permissions: " + definition.name());
        }
        if (definition.readOnly() && definition.destructive()) {
            throw new IllegalArgumentException("read-only tool cannot be destructive: " + definition.name());
        }
        if (!definition.readOnly() && !definition.destructive()) {
            throw new IllegalArgumentException("state-changing tool must declare destructive=true: " + definition.name());
        }
        if (definition.destructive() && !definition.requiresApproval()) {
            throw new IllegalArgumentException("destructive tool must require approval: " + definition.name());
        }
        if (definition.supportedOperatingSystems().isEmpty()) {
            throw new IllegalArgumentException("supportedOperatingSystems must not be empty: " + definition.name());
        }
        if (definition.timeoutMs() <= 0 || definition.timeoutMs() > 60_000) {
            throw new IllegalArgumentException("tool timeoutMs must be between 1 and 60000: " + definition.name());
        }
        if (definition.outputLimitBytes() <= 0 || definition.outputLimitBytes() > 1_048_576) {
            throw new IllegalArgumentException("tool output limit must be between 1 and 1048576: " + definition.name());
        }
        if (definition.verifier() == null || definition.verifier().isBlank()
                || !verifierNames.contains(definition.verifier())) {
            throw new IllegalArgumentException("tool references missing verifier: " + definition.name());
        }
        if (!definition.enabled()) {
            throw new IllegalArgumentException("disabled tool must not be registered: " + definition.name());
        }
        if (definition.mcpExposed() && !MCP_EXPOSURE_ALLOWLIST.contains(definition.name())) {
            throw new IllegalArgumentException("tool is not in the explicit MCP exposure allowlist: " + definition.name());
        }
    }

    private boolean validName(String name) {
        return name != null && name.matches("^[a-z][a-z0-9_]{1,63}$");
    }

    private void validateObjectSchema(String toolName, String field, Map<String, Object> schema, boolean output) {
        if (!"object".equals(schema.get("type"))) {
            throw new IllegalArgumentException(field + " root type must be object: " + toolName);
        }
        if (!(schema.get("properties") instanceof Map<?, ?> properties)) {
            throw new IllegalArgumentException(field + " properties must be an object: " + toolName);
        }
        if (!Boolean.FALSE.equals(schema.get("additionalProperties"))) {
            if (!(output && Boolean.TRUE.equals(schema.get("additionalProperties")))) {
                throw new IllegalArgumentException(field + " additionalProperties must be false: " + toolName);
            }
        }
        Object requiredValue = schema.get("required");
        if (!(requiredValue instanceof List<?> required)) {
            throw new IllegalArgumentException(field + " required must be an array: " + toolName);
        }
        for (Object key : required) {
            if (!(key instanceof String) || !properties.containsKey(key)) {
                throw new IllegalArgumentException(field + " required key is not declared: " + toolName);
            }
        }
        for (Map.Entry<?, ?> entry : properties.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !key.matches("^[A-Za-z][A-Za-z0-9_]{0,63}$")
                    || !(entry.getValue() instanceof Map<?, ?> property)
                    || !(property.get("type") instanceof String)) {
                throw new IllegalArgumentException(field + " contains an invalid property schema: " + toolName);
            }
        }
    }
}

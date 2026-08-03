package com.cup.opsagent.tool.core;

import com.cup.opsagent.tool.builtin.OpenPortsTool;
import com.cup.opsagent.tool.builtin.PortUsageTool;
import com.cup.opsagent.tool.builtin.RestartServiceTool;
import com.cup.opsagent.tool.builtin.ServiceStatusTool;
import com.cup.opsagent.tool.builtin.SystemLoadTool;
import com.cup.opsagent.tool.builtin.TopProcessesTool;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolRegistryTest {

    @Test
    void shouldRegisterOnlyExplicitMvpAllowlistTools() {
        ToolRegistry registry = new ToolRegistry(List.of(
                tool(SystemLoadTool.NAME, RiskLevel.LOW, true, false),
                tool(TopProcessesTool.NAME, RiskLevel.LOW, true, false),
                tool(OpenPortsTool.NAME, RiskLevel.LOW, true, false),
                tool(PortUsageTool.NAME, RiskLevel.LOW, true, false),
                tool(ServiceStatusTool.NAME, RiskLevel.LOW, true, false),
                tool(RestartServiceTool.NAME, RiskLevel.MEDIUM, false, true)
        ));

        assertThat(registry.exists(SystemLoadTool.NAME)).isTrue();
        assertThat(registry.exists(RestartServiceTool.NAME)).isTrue();
        assertThat(registry.listDefinitions()).hasSize(6);
    }

    @Test
    void shouldAllowAdditionalGovernedPluginWithoutMcpExposure() {
        List<OpsTool> tools = List.of(
                tool(SystemLoadTool.NAME, RiskLevel.LOW, true, false),
                tool(TopProcessesTool.NAME, RiskLevel.LOW, true, false),
                tool(OpenPortsTool.NAME, RiskLevel.LOW, true, false),
                tool(PortUsageTool.NAME, RiskLevel.LOW, true, false),
                tool(ServiceStatusTool.NAME, RiskLevel.LOW, true, false),
                tool(RestartServiceTool.NAME, RiskLevel.MEDIUM, false, true),
                tool("inspect_custom", RiskLevel.LOW, true, false)
        );

        ToolRegistry registry = new ToolRegistry(tools);

        assertThat(registry.exists("inspect_custom")).isTrue();
        assertThat(registry.findDefinition("inspect_custom").orElseThrow().mcpExposed()).isFalse();
    }

    @Test
    void shouldRejectStateChangingToolWithoutApproval() {
        List<OpsTool> tools = List.of(
                tool(SystemLoadTool.NAME, RiskLevel.LOW, true, false),
                tool(TopProcessesTool.NAME, RiskLevel.LOW, true, false),
                tool(OpenPortsTool.NAME, RiskLevel.LOW, true, false),
                tool(PortUsageTool.NAME, RiskLevel.LOW, true, false),
                tool(ServiceStatusTool.NAME, RiskLevel.LOW, true, false),
                tool("unsafe_change", RiskLevel.HIGH, false, false)
        );

        assertThatThrownBy(() -> new ToolRegistry(tools))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("destructive tool must require approval");
    }

    @Test
    void shouldRejectDuplicateNamesMalformedSchemasAndMissingVerifier() {
        OpsTool first = tool("inspect_custom", RiskLevel.LOW, true, false);
        OpsTool duplicate = tool("inspect_custom", RiskLevel.LOW, true, false);
        assertThatThrownBy(() -> new ToolRegistry(List.of(first, duplicate)))
                .hasMessageContaining("duplicate tool name");

        Map<String, Object> openSchema = Map.of(
                "type", "object", "properties", Map.of(), "required", List.of(),
                "additionalProperties", true);
        ToolDefinition malformed = governedDefinition("inspect_malformed", openSchema,
                "ReadOnlyToolVerifier", false);
        assertThatThrownBy(() -> new ToolRegistry(List.of(new StubOpsTool(malformed))))
                .hasMessageContaining("additionalProperties must be false");

        ToolDefinition missingVerifier = governedDefinition("inspect_missing_verifier",
                ToolSchemas.emptyObjectSchema(), "NoSuchVerifier", false);
        assertThatThrownBy(() -> new ToolRegistry(List.of(new StubOpsTool(missingVerifier))))
                .hasMessageContaining("missing verifier");
    }

    @Test
    void shouldRejectMcpExposureOutsideServerAllowlist() {
        ToolDefinition exposed = governedDefinition("inspect_custom", ToolSchemas.emptyObjectSchema(),
                "ReadOnlyToolVerifier", true);

        assertThatThrownBy(() -> new ToolRegistry(List.of(new StubOpsTool(exposed))))
                .hasMessageContaining("explicit MCP exposure allowlist");
    }

    @Test
    void shouldAllowNewGovernedInspectionFamiliesForMcpExposure() {
        ToolRegistry registry = new ToolRegistry(List.of(
                new StubOpsTool(governedDefinition("inspect_filesystem", ToolSchemas.emptyObjectSchema(),
                        "ReadOnlyToolVerifier", true)),
                new StubOpsTool(governedDefinition("inspect_containers", ToolSchemas.emptyObjectSchema(),
                        "ReadOnlyToolVerifier", true)),
                new StubOpsTool(governedDefinition("inspect_security", ToolSchemas.emptyObjectSchema(),
                        "ReadOnlyToolVerifier", true))));

        assertThat(registry.listMcpExposedDefinitions()).extracting(ToolDefinition::name)
                .containsExactly("inspect_containers", "inspect_filesystem", "inspect_security");
    }

    private OpsTool tool(String name, RiskLevel riskLevel, boolean readOnly, boolean requiresApproval) {
        ToolDefinition definition = new ToolDefinition(
                name,
                name + " test tool",
                Map.of(),
                riskLevel,
                readOnly,
                requiresApproval,
                readOnly ? PermissionRequirement.READ_ONLY_OS : PermissionRequirement.SERVICE_CONTROL,
                1000,
                1024,
                true
        );
        return new StubOpsTool(definition);
    }

    private ToolDefinition governedDefinition(
            String name,
            Map<String, Object> inputSchema,
            String verifier,
            boolean mcpExposed
    ) {
        return new ToolDefinition(
                name, "1.0.0", name, name + " governed tool", inputSchema,
                ToolSchemas.evidenceOutputSchema(), RiskLevel.LOW,
                Set.of(PermissionRequirement.READ_ONLY_OS), true, false, false,
                ToolIdempotency.SAFE_RETRY, Set.of("linux"), 1_000, 1_024,
                verifier, RollbackCapability.NONE, mcpExposed, true, OutputSensitivity.INTERNAL);
    }

    private record StubOpsTool(ToolDefinition definition) implements OpsTool {
        @Override
        public ToolExecutionResult execute(ToolCall call) {
            return new ToolExecutionResult(definition.name(), true, "", "", 0, 0, Instant.now());
        }
    }
}

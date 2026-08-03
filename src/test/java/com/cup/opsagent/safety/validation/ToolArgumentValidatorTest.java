package com.cup.opsagent.safety.validation;

import com.cup.opsagent.tool.core.OutputSensitivity;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.RollbackCapability;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.cup.opsagent.tool.core.ToolSchemas;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ToolArgumentValidatorTest {

    private final ToolArgumentValidator validator = new ToolArgumentValidator();

    @Test
    void enforcesOperationSpecificRequiredFields() {
        assertThat(validator.validate(definition("inspect_process"),
                Map.of("operation", "DETAIL")).ruleIds()).containsExactly("ARG-REQUIRED");
        assertThat(validator.validate(definition("inspect_process"),
                Map.of("operation", "PORT_OWNER", "port", 443)).valid()).isTrue();
        assertThat(validator.validate(definition("inspect_logs"),
                Map.of("operation", "SERVICE", "minutes", 5)).ruleIds()).containsExactly("ARG-REQUIRED");
        assertThat(validator.validate(definition("inspect_services"),
                Map.of("operation", "FAILED")).valid()).isTrue();
        assertThat(validator.validate(definition("inspect_filesystem"),
                Map.of("operation", "DIRECTORY_USAGE")).ruleIds()).containsExactly("ARG-REQUIRED");
        assertThat(validator.validate(definition("inspect_filesystem"),
                Map.of("operation", "DIRECTORY_USAGE", "scope", "VAR")).valid()).isTrue();
        assertThat(validator.validate(definition("inspect_containers"),
                Map.of("operation", "HEALTH")).valid()).isTrue();
        assertThat(validator.validate(definition("inspect_security"),
                Map.of("operation", "LOGIN_FAILURES", "minutes", 30, "lines", 50)).valid()).isTrue();
    }

    @Test
    void rejectsOutOfRangeAndUnexpectedArguments() {
        assertThat(validator.validate(definition("inspect_process"),
                Map.of("operation", "DETAIL", "pid", 0)).ruleIds()).containsExactly("ARG-PID");
        assertThat(validator.validate(definition("inspect_network"),
                Map.of("operation", "SOCKET_OWNER", "port", 65_536)).ruleIds()).containsExactly("ARG-PORT");
        assertThat(validator.validate(definition("inspect_network"),
                Map.of("operation", "INTERFACES", "interfaceName", "eth0;id")).ruleIds())
                .containsExactly("ARG-INTERFACE-NAME");
        assertThat(validator.validate(definition("inspect_resources"),
                Map.of("operation", "LOAD", "path", "/etc")).ruleIds())
                .containsExactly("ARG-OPERATION-FIELDS");
        assertThat(validator.validate(definition("inspect_filesystem"),
                Map.of("operation", "DIRECTORY_USAGE", "scope", "ROOT")).ruleIds())
                .containsExactly("ARG-SCOPE");
        assertThat(validator.validate(definition("inspect_containers"),
                Map.of("operation", "EXEC", "command", "id")).ruleIds())
                .containsExactly("ARG-OPERATION-UNSUPPORTED");
        assertThat(validator.validate(definition("inspect_security"),
                Map.of("operation", "FIREWALL", "lines", 20)).ruleIds())
                .containsExactly("ARG-OPERATION-FIELDS");
    }

    private ToolDefinition definition(String name) {
        return new ToolDefinition(
                name, "1.0.0", "Fixture", "Fixture definition",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.stringProperty("operation", 64),
                        "pid", ToolSchemas.integerProperty("pid", 1, 4_194_304),
                        "port", ToolSchemas.integerProperty("port", 1, 65_535),
                        "serviceName", ToolSchemas.stringProperty("service", 128),
                        "interfaceName", ToolSchemas.stringProperty("interface", 32),
                        "scope", ToolSchemas.stringProperty("scope", 16),
                        "minutes", ToolSchemas.integerProperty("minutes", 1, 1_440),
                        "lines", ToolSchemas.integerProperty("lines", 1, 500)), List.of("operation")),
                ToolSchemas.evidenceOutputSchema(), RiskLevel.LOW,
                Set.of(PermissionRequirement.READ_ONLY_OS), true, false, false,
                ToolIdempotency.SAFE_RETRY, Set.of("linux"), 1_000, 1_024,
                "ReadOnlyToolVerifier", RollbackCapability.NONE, false, true, OutputSensitivity.INTERNAL);
    }
}

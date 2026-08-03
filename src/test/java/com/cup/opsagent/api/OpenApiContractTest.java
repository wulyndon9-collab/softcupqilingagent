package com.cup.opsagent.api;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiContractTest {

    @Test
    void staticContractParsesAndContainsSecurityCriticalEndpoints() throws Exception {
        String source = Files.readString(Path.of("docs", "openapi.yaml"));
        Map<String, Object> document = new Yaml().load(source);

        assertThat(document.get("openapi")).isEqualTo("3.1.0");
        assertThat(document.get("security")).isNotNull();
        assertThat(document.get("paths")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsKeys(
                        "/api/approvals/execute",
                        "/api/executions/{executionId}",
                        "/api/executions/{executionId}/cancel",
                        "/api/executions/{executionId}/recover",
                        "/api/audit/traces/{traceId}/integrity");
    }
}

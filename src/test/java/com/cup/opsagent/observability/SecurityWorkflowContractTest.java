package com.cup.opsagent.observability;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityWorkflowContractTest {

    @Test
    void securityWorkflowParsesAndKeepsRequiredGates() throws Exception {
        String workflow = Files.readString(Path.of(".github", "workflows", "security-ci.yml"));
        Object parsed = new Yaml().load(workflow);

        assertThat(parsed).isNotNull();
        assertThat(workflow)
                .contains("github/codeql-action/init@v4")
                .contains("github/codeql-action/analyze@v4")
                .contains("actions/dependency-review-action@v4")
                .contains("fail-on-severity: moderate")
                .doesNotContain("pull_request_target", "secrets:", "permissions: write-all");
    }
}

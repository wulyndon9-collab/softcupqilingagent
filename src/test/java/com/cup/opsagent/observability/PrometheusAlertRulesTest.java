package com.cup.opsagent.observability;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PrometheusAlertRulesTest {

    @Test
    @SuppressWarnings("unchecked")
    void alertRulesAreValidYamlAndCoverCriticalStateBoundaries() throws IOException {
        Path rulesFile = Path.of("deploy", "observability", "prometheus-alerts.yml");
        Map<String, Object> document;
        try (var reader = Files.newBufferedReader(rulesFile)) {
            document = new Yaml().load(reader);
        }

        List<Map<String, Object>> groups = (List<Map<String, Object>>) document.get("groups");
        assertThat(groups).isNotEmpty();
        List<Map<String, Object>> rules = groups.stream()
                .flatMap(group -> ((List<Map<String, Object>>) group.get("rules")).stream())
                .toList();
        assertThat(rules).allSatisfy(rule -> {
            assertThat(rule.get("alert")).isInstanceOf(String.class);
            assertThat(rule.get("expr")).isInstanceOf(String.class);
            assertThat(String.valueOf(rule.get("expr"))).doesNotContain("actorId", "executionId", "traceId");
        });
        assertThat(rules.stream().map(rule -> String.valueOf(rule.get("alert"))))
                .contains("SafeOpsAuditIntegrityFailure", "SafeOpsAuditAnchorPublicationFailure",
                        "SafeOpsAuditAnchorBacklog", "SafeOpsExecutionRecoveryRequired",
                        "SafeOpsWorkerCycleFailures", "SafeOpsDatabasePoolSaturation");
    }
}

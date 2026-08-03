package com.cup.opsagent.tool.os;

import com.cup.opsagent.executor.restricted.RestrictedExecutionRequest;
import com.cup.opsagent.executor.restricted.RestrictedExecutor;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolSchemaSnapshotTest {

    private static final Map<String, String> INPUT_SCHEMA_SHA256 = Map.of(
            "inspect_containers", "e4ade71d6227e3bae37c9c13b7287e1bf4dd210c50f3ed1bc2911995f872e4ee",
            "inspect_filesystem", "73739f8ab5206f07e28c47e7da79938229f172a1fc7880d4d88efc443e7833c8",
            "inspect_logs", "accad4a73c3b40d67deabfb277697d2300fb2105bd0853a3002a5ffa7c560cd1",
            "inspect_network", "9b93d1a09f1331fe3552f2f645d310e84f65016626c55519fceeeac1d916a7ad",
            "inspect_process", "d9a461c40116fbb0f0ebf502170baa348a2ecb6b541396895f53f218a418a27c",
            "inspect_resources", "f8ed9fa3e67a38f25c52503f2af669b432cc6d6d9b70df45d756165a21b899f6",
            "inspect_security", "3c139464f534b164b11931adba306a100f4ac1bd00caffbba5aeb02afcf77a17",
            "inspect_services", "8d4782dccd83be69526f4513b453b7fe14bf46f4519a2b655ef868c988b4c258");

    @Test
    void inputSchemasMatchReviewedSnapshots() throws Exception {
        RestrictedExecutor unused = new RestrictedExecutor() {
            public ToolExecutionResult execute(RestrictedExecutionRequest request) { throw new AssertionError(); }
            public String executorType() { return "snapshot"; }
        };
        List<OpsTool> tools = List.of(
                new ProcessInspectionTool(unused, null), new NetworkInspectionTool(unused, null),
                new LogInspectionTool(unused, null), new ServiceInspectionTool(unused, null),
                new ResourceInspectionTool(unused, null), new FilesystemInspectionTool(unused, null),
                new ContainerInspectionTool(unused, null), new SecurityInspectionTool(unused, null));
        ObjectMapper mapper = new ObjectMapper();
        Map<String, String> actual = new java.util.TreeMap<>();
        for (OpsTool tool : tools) {
            byte[] json = mapper.writeValueAsBytes(tool.definition().inputSchema());
            actual.put(tool.definition().name(), java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(json)));
        }
        assertThat(actual).isEqualTo(INPUT_SCHEMA_SHA256);
    }
}

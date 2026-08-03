package com.cup.opsagent.mcp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class McpExecutionBoundaryArchitectureTest {

    private static final String OPS_TOOL = "com/cup/opsagent/tool/core/OpsTool";
    private static final String PROCESS_BUILDER = "java/lang/ProcessBuilder";

    @Test
    void protocolLayerCannotReferenceOpsToolExecution() throws Exception {
        Path classes = mainClasses();

        assertThat(classText(classes.resolve("com/cup/opsagent/mcp/McpProtocolAdapter.class")))
                .as("the MCP protocol adapter must delegate to application services, never to OpsTool")
                .doesNotContain(OPS_TOOL);
        assertThat(classText(classes.resolve("com/cup/opsagent/mcp/McpServerProtocolFactory.class")))
                .as("the MCP handler factory must not acquire operating-system execution capability")
                .doesNotContain(OPS_TOOL);
    }

    @Test
    void processBuilderIsCentralizedInTheProcessLauncher() throws Exception {
        Path classes = mainClasses();
        List<String> processBuilderOwners;
        try (var files = Files.walk(classes)) {
            processBuilderOwners = files
                    .filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> classText(path).contains(PROCESS_BUILDER))
                    .map(classes::relativize)
                    .map(path -> path.toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }

        assertThat(processBuilderOwners)
                .as("all command launches must pass the injectable, fixed-argv ProcessLauncher boundary")
                .containsExactly("com/cup/opsagent/executor/ProcessBuilderProcessLauncher.class");
    }

    private Path mainClasses() throws URISyntaxException {
        return Path.of(McpExecutionBoundaryArchitectureTest.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).resolveSibling("classes");
    }

    private String classText(Path path) {
        try {
            return new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1);
        } catch (IOException exception) {
            throw new IllegalStateException("failed to inspect compiled class " + path, exception);
        }
    }
}

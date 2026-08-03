package com.cup.opsagent.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class McpStdioProcessSmokeTest {

    @Test
    void speaksMcpOverStdioWithoutWritingLogsToStdout() throws Exception {
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process process = new ProcessBuilder(
                executable, "-cp", classpath, "com.cup.opsagent.OpsAgentApplication",
                "--spring.profiles.active=test,mcp-stdio",
                "--ops-agent.execution.worker.enabled=false",
                "--ops-agent.audit.anchor.worker.enabled=false",
                "--ops-agent.rate-limit.enabled=false",
                "--logging.level.root=INFO")
                .redirectErrorStream(false)
                .start();
        LinkedBlockingQueue<String> protocolLines = new LinkedBlockingQueue<>();
        StringBuilder protocolCapture = new StringBuilder();
        CompletableFuture<Void> stdout = CompletableFuture.runAsync(() -> {
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isBlank()) {
                        synchronized (protocolCapture) {
                            protocolCapture.append(line).append('\n');
                        }
                        protocolLines.add(line);
                    }
                }
            } catch (java.io.IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
        });
        CompletableFuture<String> stderr = CompletableFuture.supplyAsync(
                () -> read(process.getErrorStream()));
        try {
            ObjectMapper mapper = new ObjectMapper();
            write(process, """
                    {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"stdio-smoke","version":"1.0.0"}}}
                    """);
            JsonNode initialize = response(protocolLines, mapper);
            write(process, """
                    {"jsonrpc":"2.0","method":"notifications/initialized","params":{}}
                    {"jsonrpc":"2.0","id":2,"method":"ping","params":{}}
                    """);
            JsonNode ping = response(protocolLines, mapper);
            write(process, """
                    {"jsonrpc":"2.0","id":3,"method":"tools/list","params":{}}
                    """);
            JsonNode tools = response(protocolLines, mapper);
            process.getOutputStream().close();

            assertThat(process.waitFor(45, TimeUnit.SECONDS)).as("stdio server exits after EOF").isTrue();
            stdout.get(5, TimeUnit.SECONDS);
            String protocolOutput = protocolCapture.toString();
            String diagnosticOutput = stderr.get(5, TimeUnit.SECONDS);

            for (String line : protocolOutput.lines().filter(line -> !line.isBlank()).toList()) {
                assertThat(line).as("stdout must contain protocol frames only").startsWith("{");
            }
            assertThat(List.of(initialize, ping, tools)).as("exit=%s stderr=%s stdout=%s",
                            process.exitValue(), diagnosticOutput, protocolOutput)
                    .extracting(node -> node.path("id").asInt()).containsExactly(1, 2, 3);
            assertThat(initialize.path("result").path("protocolVersion").asText()).isEqualTo("2025-11-25");
            assertThat(tools.path("result").path("tools")).hasSize(8);
            List<String> toolNames = new java.util.ArrayList<>();
            tools.path("result").path("tools").forEach(tool -> toolNames.add(tool.path("name").asText()));
            assertThat(toolNames).containsExactly(
                    "inspect_containers", "inspect_filesystem", "inspect_logs", "inspect_network",
                    "inspect_process", "inspect_resources", "inspect_security", "inspect_services");
            assertThat(protocolOutput).doesNotContain("Spring Boot", "Started OpsAgentApplication");
            assertThat(diagnosticOutput).contains("Starting OpsAgentApplication");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private void write(Process process, String frames) throws java.io.IOException {
        process.getOutputStream().write(frames.getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().flush();
    }

    private JsonNode response(LinkedBlockingQueue<String> lines, ObjectMapper mapper) throws Exception {
        String line = lines.poll(35, TimeUnit.SECONDS);
        assertThat(line).as("stdio response arrived before timeout").isNotNull();
        return mapper.readTree(line);
    }

    private String read(java.io.InputStream input) {
        try (input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
    }
}

package com.cup.opsagent.os;

import com.cup.opsagent.executor.ProcessBuilderProcessLauncher;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class JvmCapabilityProbe implements CapabilityProbe {

    private final ProcessBuilderProcessLauncher processLauncher = new ProcessBuilderProcessLauncher();

    @Override
    public String osName() {
        return System.getProperty("os.name", "unknown");
    }

    @Override
    public String currentAccount() {
        return System.getProperty("user.name", "unknown");
    }

    @Override
    public String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception exception) {
            return "unknown-host";
        }
    }

    @Override
    public boolean exists(Path path) {
        return Files.exists(path);
    }

    @Override
    public boolean executable(Path path) {
        return path.isAbsolute() && Files.isRegularFile(path) && Files.isExecutable(path);
    }

    @Override
    public String readFixedFile(Path path, int maxBytes) {
        try (InputStream input = Files.newInputStream(path)) {
            return new String(input.readNBytes(maxBytes), StandardCharsets.UTF_8);
        } catch (IOException | SecurityException exception) {
            return "";
        }
    }

    @Override
    public ProbeResult runVersion(List<String> argv, Duration timeout, int maxBytes) {
        if (argv == null || argv.isEmpty() || !Path.of(argv.getFirst()).isAbsolute()) {
            return new ProbeResult(false, "");
        }
        Process process = null;
        try {
            process = processLauncher.start(argv, true);
            boolean completed = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!completed) {
                process.destroyForcibly();
                return new ProbeResult(false, "");
            }
            return new ProbeResult(process.exitValue() == 0, readLimited(process.getInputStream(), maxBytes));
        } catch (IOException | InterruptedException | RuntimeException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new ProbeResult(false, "");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private String readLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[256];
        while (buffer.size() < maxBytes) {
            int read = input.read(chunk, 0, Math.min(chunk.length, maxBytes - buffer.size()));
            if (read < 0) {
                break;
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}

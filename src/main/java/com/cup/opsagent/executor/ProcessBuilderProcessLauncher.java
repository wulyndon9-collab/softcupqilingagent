package com.cup.opsagent.executor;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class ProcessBuilderProcessLauncher implements ProcessLauncher {

    private static final Pattern SAFE_XDG_RUNTIME_DIR = Pattern.compile("^/run/user/(0|[1-9][0-9]{0,9})$");

    @Override
    public Process start(List<String> command) throws IOException {
        return start(command, false);
    }

    public Process start(List<String> command, boolean redirectErrorStream) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectInput(ProcessBuilder.Redirect.PIPE);
        builder.redirectErrorStream(redirectErrorStream);
        Map<String, String> safeEnvironment = sanitizedEnvironment(builder.environment());
        builder.environment().clear();
        builder.environment().putAll(safeEnvironment);
        return builder.start();
    }

    static Map<String, String> sanitizedEnvironment(Map<String, String> source) {
        Map<String, String> safe = new LinkedHashMap<>();
        if (source != null) {
            String path = source.get("PATH");
            if (path != null && !path.isBlank() && path.length() <= 4096) {
                safe.put("PATH", path);
            }
            String xdgRuntimeDir = source.get("XDG_RUNTIME_DIR");
            if (xdgRuntimeDir != null && SAFE_XDG_RUNTIME_DIR.matcher(xdgRuntimeDir).matches()) {
                safe.put("XDG_RUNTIME_DIR", xdgRuntimeDir);
            }
        }
        safe.put("LANG", "C.UTF-8");
        safe.put("LC_ALL", "C.UTF-8");
        return Map.copyOf(safe);
    }
}

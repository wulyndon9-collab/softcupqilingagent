package com.cup.opsagent.os;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

public interface CapabilityProbe {
    String osName();

    String currentAccount();

    String hostName();

    boolean exists(Path path);

    boolean executable(Path path);

    String readFixedFile(Path path, int maxBytes);

    ProbeResult runVersion(List<String> argv, Duration timeout, int maxBytes);
}

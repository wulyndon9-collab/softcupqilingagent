package com.cup.opsagent.ratelimit;

import java.time.Duration;

public record RateLimitPolicy(int permits, Duration window) {
    public RateLimitPolicy {
        if (permits < 1 || window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("rate limit policy requires positive permits and window");
        }
    }
}

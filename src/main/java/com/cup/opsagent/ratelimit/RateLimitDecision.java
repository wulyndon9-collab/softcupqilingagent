package com.cup.opsagent.ratelimit;

import java.time.Duration;

public record RateLimitDecision(boolean allowed, int remaining, Duration retryAfter) {
    public static RateLimitDecision allowed(int remaining) {
        return new RateLimitDecision(true, Math.max(remaining, 0), Duration.ZERO);
    }

    public static RateLimitDecision denied(Duration retryAfter) {
        return new RateLimitDecision(false, 0, retryAfter == null ? Duration.ofSeconds(1) : retryAfter);
    }
}

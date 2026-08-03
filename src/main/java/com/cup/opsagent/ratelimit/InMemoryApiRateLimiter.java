package com.cup.opsagent.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryApiRateLimiter implements ApiRateLimiter {

    private static final int MAX_KEYS = 10_000;

    private final ConcurrentHashMap<RateLimitKey, Window> windows = new ConcurrentHashMap<>();

    @Override
    public RateLimitDecision consume(RateLimitKey key, RateLimitPolicy policy, Instant now) {
        if (key == null || policy == null || now == null) {
            throw new IllegalArgumentException("rate limit key, policy and time are required");
        }
        if (!windows.containsKey(key) && windows.size() >= MAX_KEYS) {
            removeExpired(now);
            if (windows.size() >= MAX_KEYS) {
                return RateLimitDecision.denied(Duration.ofSeconds(1));
            }
        }
        Window window = windows.compute(key, (ignored, current) -> {
            if (current == null || !current.expiresAt().isAfter(now)) {
                return new Window(1, now.plus(policy.window()));
            }
            return current.count() >= policy.permits()
                    ? new Window(policy.permits() + 1, current.expiresAt())
                    : new Window(current.count() + 1, current.expiresAt());
        });
        if (window.count() > policy.permits()) {
            return RateLimitDecision.denied(Duration.between(now, window.expiresAt()));
        }
        if (window.count() == policy.permits()) {
            return RateLimitDecision.allowed(0);
        }
        return RateLimitDecision.allowed(policy.permits() - window.count());
    }

    private void removeExpired(Instant now) {
        windows.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
    }

    private record Window(int count, Instant expiresAt) {
    }
}

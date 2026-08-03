package com.cup.opsagent.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryApiRateLimiterTest {

    private static final Instant NOW = Instant.parse("2026-07-14T09:00:00Z");
    private static final RateLimitKey KEY = new RateLimitKey("chat", "actor-a", "127.0.0.1");

    @Test
    void concurrentRequestsCannotExceedPermitCount() throws Exception {
        InMemoryApiRateLimiter limiter = new InMemoryApiRateLimiter();
        RateLimitPolicy policy = new RateLimitPolicy(10, Duration.ofMinutes(1));
        try (var executor = Executors.newFixedThreadPool(20)) {
            var tasks = java.util.stream.IntStream.range(0, 100)
                    .<Callable<Boolean>>mapToObj(index -> () -> limiter.consume(KEY, policy, NOW).allowed())
                    .toList();
            long allowed = executor.invokeAll(tasks).stream().filter(future -> {
                try {
                    return future.get();
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            }).count();

            assertThat(allowed).isEqualTo(10);
        }
    }

    @Test
    void windowExpiryAndActorKeyResetCapacity() {
        InMemoryApiRateLimiter limiter = new InMemoryApiRateLimiter();
        RateLimitPolicy policy = new RateLimitPolicy(1, Duration.ofSeconds(30));

        assertThat(limiter.consume(KEY, policy, NOW).allowed()).isTrue();
        assertThat(limiter.consume(KEY, policy, NOW.plusSeconds(1)).allowed()).isFalse();
        assertThat(limiter.consume(
                new RateLimitKey("chat", "actor-b", "127.0.0.1"), policy, NOW).allowed()).isTrue();
        assertThat(limiter.consume(KEY, policy, NOW.plusSeconds(31)).allowed()).isTrue();
    }
}

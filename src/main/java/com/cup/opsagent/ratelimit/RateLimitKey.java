package com.cup.opsagent.ratelimit;

public record RateLimitKey(
        String policy,
        String actorId,
        String clientAddress
) {
}

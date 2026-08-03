package com.cup.opsagent.ratelimit;

import java.time.Instant;

/**
 * Replace this SPI with a shared Redis/Bucket4j implementation when more than one API replica is deployed.
 */
public interface ApiRateLimiter {
    RateLimitDecision consume(RateLimitKey key, RateLimitPolicy policy, Instant now);
}

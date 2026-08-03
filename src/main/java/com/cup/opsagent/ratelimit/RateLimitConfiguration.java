package com.cup.opsagent.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimitConfiguration {

    @Bean
    @ConditionalOnMissingBean(ApiRateLimiter.class)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "ops-agent.rate-limit",
            name = "mode",
            havingValue = "in-memory",
            matchIfMissing = true
    )
    ApiRateLimiter apiRateLimiter() {
        return new InMemoryApiRateLimiter();
    }
}

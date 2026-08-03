package com.cup.opsagent.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AuditAnchorConfiguration {

    @Bean
    @ConditionalOnMissingBean(AuditAnchorPublisher.class)
    @ConditionalOnProperty(
            prefix = "ops-agent.audit.anchor",
            name = "mode",
            havingValue = "local",
            matchIfMissing = true
    )
    AuditAnchorPublisher inMemoryAuditAnchorPublisher(
            @Value("${ops-agent.audit.anchor.local-capacity:10000}") int capacity
    ) {
        return new InMemoryAuditAnchorPublisher(capacity);
    }
}

package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.os.OperatingSystemCapabilityDetector;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RestrictedExecutorConfiguration {

    @Bean
    @ConditionalOnMissingBean(RestrictedExecutor.class)
    @ConditionalOnProperty(
            prefix = "ops-agent.restricted-executor",
            name = "mode",
            havingValue = "local-read-only",
            matchIfMissing = true
    )
    RestrictedExecutor localRestrictedExecutor(
            OperatingSystemCapabilityDetector detector,
            RestrictedOperationCatalog catalog
    ) {
        return new LocalRestrictedExecutor(detector, catalog);
    }
}

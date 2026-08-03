package com.cup.opsagent.execution;

import com.cup.opsagent.tool.core.ToolRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ExecutionBackendConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExecutionBackend.class)
    @ConditionalOnProperty(
            prefix = "ops-agent.execution",
            name = "backend",
            havingValue = "local",
            matchIfMissing = true
    )
    ExecutionBackend localExecutionBackend(ToolRegistry toolRegistry) {
        return new LocalExecutionBackend(toolRegistry);
    }
}

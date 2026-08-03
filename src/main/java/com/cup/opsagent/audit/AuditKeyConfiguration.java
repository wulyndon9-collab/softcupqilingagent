package com.cup.opsagent.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AuditKeyConfiguration {

    @Bean
    @ConditionalOnMissingBean(AuditKeyProvider.class)
    @ConditionalOnProperty(
            prefix = "ops-agent.audit",
            name = "key-provider",
            havingValue = "local",
            matchIfMissing = true
    )
    AuditKeyProvider localAuditKeyProvider(
            @Value("${ops-agent.audit.hmac-key-id:" + LocalAuditKeyProvider.DEVELOPMENT_KEY_ID + "}") String keyId,
            @Value("${ops-agent.audit.hmac-key:" + LocalAuditKeyProvider.DEVELOPMENT_SECRET + "}") String secret
    ) {
        return new LocalAuditKeyProvider(keyId, secret);
    }

    @Bean
    @ConditionalOnMissingBean(AuditKeyProvider.class)
    @ConditionalOnProperty(prefix = "ops-agent.audit", name = "key-provider", havingValue = "file")
    AuditKeyProvider mountedFileAuditKeyProvider(
            @Value("${ops-agent.audit.key-directory:}") String keyDirectory,
            @Value("${ops-agent.audit.current-key-id:}") String currentKeyId
    ) {
        MountedFileAuditKeyProvider provider = new MountedFileAuditKeyProvider(keyDirectory, currentKeyId);
        provider.currentKey();
        return provider;
    }
}

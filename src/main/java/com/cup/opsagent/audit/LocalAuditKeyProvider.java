package com.cup.opsagent.audit;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

public class LocalAuditKeyProvider implements AuditKeyProvider {

    static final String DEVELOPMENT_KEY_ID = "local-development-v1";
    static final String DEVELOPMENT_SECRET = "local-development-only-audit-key-change-me";

    private final AuditSigningKey key;

    public LocalAuditKeyProvider(String keyId, String secret) {
        this.key = new AuditSigningKey(keyId, secret.getBytes(StandardCharsets.UTF_8));
    }

    static LocalAuditKeyProvider development() {
        return new LocalAuditKeyProvider(DEVELOPMENT_KEY_ID, DEVELOPMENT_SECRET);
    }

    @Override
    public AuditSigningKey currentKey() {
        return key;
    }

    @Override
    public Optional<AuditSigningKey> findKey(String keyId) {
        return key.keyId().equals(keyId) ? Optional.of(key) : Optional.empty();
    }
}

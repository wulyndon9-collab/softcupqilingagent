package com.cup.opsagent.audit;

import java.util.Arrays;

public record AuditSigningKey(String keyId, byte[] secret) {
    public AuditSigningKey {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalArgumentException("audit keyId must not be blank");
        }
        if (secret == null || secret.length < 32) {
            throw new IllegalArgumentException("audit HMAC key must contain at least 32 bytes");
        }
        secret = Arrays.copyOf(secret, secret.length);
    }

    @Override
    public byte[] secret() {
        return Arrays.copyOf(secret, secret.length);
    }

    @Override
    public String toString() {
        return "AuditSigningKey[keyId=" + keyId + ", secret=REDACTED]";
    }
}

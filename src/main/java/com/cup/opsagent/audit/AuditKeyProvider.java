package com.cup.opsagent.audit;

import java.util.Optional;

public interface AuditKeyProvider {

    AuditSigningKey currentKey();

    Optional<AuditSigningKey> findKey(String keyId);
}

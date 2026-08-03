package com.cup.opsagent.audit;

/**
 * External immutability boundary for audit chain heads.
 * Implementations must be idempotent by {@link AuditAnchor#anchorId()}, use bounded timeouts,
 * authenticate the destination, and reject a conflicting payload for an existing anchor ID.
 */
public interface AuditAnchorPublisher {
    void publish(AuditAnchor anchor);
}

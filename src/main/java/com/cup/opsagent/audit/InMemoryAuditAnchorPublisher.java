package com.cup.opsagent.audit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Local/test substitute. It is bounded and idempotent, but deliberately not immutable or durable. */
public final class InMemoryAuditAnchorPublisher implements AuditAnchorPublisher {

    private final int capacity;
    private final Map<String, AuditAnchor> anchors = new LinkedHashMap<>();

    public InMemoryAuditAnchorPublisher(int capacity) {
        if (capacity <= 0 || capacity > 100_000) {
            throw new IllegalArgumentException("audit anchor capacity must be between 1 and 100000");
        }
        this.capacity = capacity;
    }

    @Override
    public synchronized void publish(AuditAnchor anchor) {
        if (anchor == null) {
            throw new IllegalArgumentException("audit anchor must not be null");
        }
        AuditAnchor existing = anchors.get(anchor.anchorId());
        if (existing != null && !existing.equals(anchor)) {
            throw new IllegalStateException("audit anchor ID is already bound to different evidence");
        }
        anchors.putIfAbsent(anchor.anchorId(), anchor);
        while (anchors.size() > capacity) {
            anchors.remove(anchors.keySet().iterator().next());
        }
    }

    public synchronized Optional<AuditAnchor> find(String anchorId) {
        return Optional.ofNullable(anchors.get(anchorId));
    }

    public synchronized int size() {
        return anchors.size();
    }
}

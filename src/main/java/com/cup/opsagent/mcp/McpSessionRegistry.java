package com.cup.opsagent.mcp;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

@Component
public class McpSessionRegistry {

    private final ConcurrentHashMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> retiredSessionIds = new ConcurrentHashMap<>();
    private final McpProperties properties;
    private final Clock clock;

    @Autowired
    public McpSessionRegistry(McpProperties properties) {
        this(properties, Clock.systemUTC());
    }

    McpSessionRegistry(McpProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public void bindOrValidate(String sessionId, McpIdentity identity) {
        if (sessionId == null || !sessionId.matches("^[A-Za-z0-9._:-]{8,256}$")) {
            throw new McpAccessDeniedException("MCP session is invalid");
        }
        cleanupExpired();
        Instant now = clock.instant();
        if (retiredSessionIds.containsKey(sessionId)) {
            throw new McpAccessDeniedException("MCP session is unavailable");
        }
        SessionEntry existing = sessions.get(sessionId);
        if (existing == null) {
            if (sessions.size() >= properties.getMaxSessions()) {
                throw new McpAccessDeniedException("MCP session capacity is exhausted");
            }
            SessionEntry created = new SessionEntry(identity, now,
                    new Semaphore(properties.getMaxConcurrentRequestsPerSession(), true));
            existing = sessions.putIfAbsent(sessionId, created);
            if (existing == null) {
                return;
            }
        }
        validateIdentity(sessionId, existing, identity, now);
        existing.lastAccess = now;
    }

    public <T> T withPermit(String sessionId, McpIdentity identity, Supplier<T> action) {
        bindOrValidate(sessionId, identity);
        SessionEntry entry = sessions.get(sessionId);
        if (entry == null || !entry.permits.tryAcquire()) {
            throw new McpAccessDeniedException("MCP session concurrency limit reached");
        }
        try {
            return action.get();
        } finally {
            entry.lastAccess = clock.instant();
            entry.permits.release();
        }
    }

    public void close(String sessionId, McpIdentity identity) {
        SessionEntry entry = sessions.get(sessionId);
        if (entry != null) {
            validateIdentity(sessionId, entry, identity, clock.instant());
            if (sessions.remove(sessionId, entry)) {
                retire(sessionId, clock.instant());
            }
        }
    }

    public Optional<McpIdentity> closeByTransport(String sessionId) {
        SessionEntry removed = sessions.remove(sessionId);
        if (removed != null) {
            retire(sessionId, clock.instant());
        }
        return removed == null ? Optional.empty() : Optional.of(removed.identity);
    }

    public int size() {
        cleanupExpired();
        return sessions.size();
    }

    private void validateIdentity(String sessionId, SessionEntry entry, McpIdentity identity, Instant now) {
        if (now.isAfter(entry.created.plus(properties.getSessionAbsoluteTimeout()))
                || now.isAfter(entry.lastAccess.plus(properties.getSessionIdleTimeout()))) {
            if (sessions.remove(sessionId, entry)) {
                retire(sessionId, now);
            }
            throw new McpAccessDeniedException("MCP session is unavailable");
        }
        McpIdentity bound = entry.identity;
        if (!bound.actor().actorId().equals(identity.actor().actorId())
                || !bound.transport().equals(identity.transport())
                || !bound.scopes().equals(identity.scopes())) {
            throw new McpAccessDeniedException("MCP session is unavailable");
        }
    }

    private void cleanupExpired() {
        Instant now = clock.instant();
        sessions.forEach((sessionId, entry) -> {
            if (now.isAfter(entry.created.plus(properties.getSessionAbsoluteTimeout()))
                    || now.isAfter(entry.lastAccess.plus(properties.getSessionIdleTimeout()))) {
                if (sessions.remove(sessionId, entry)) {
                    retire(sessionId, now);
                }
            }
        });
        retiredSessionIds.entrySet().removeIf(entry -> now.isAfter(entry.getValue()));
    }

    private void retire(String sessionId, Instant now) {
        retiredSessionIds.put(sessionId, now.plus(properties.getSessionAbsoluteTimeout()));
    }

    private static final class SessionEntry {
        private final McpIdentity identity;
        private final Instant created;
        private final Semaphore permits;
        private volatile Instant lastAccess;

        private SessionEntry(McpIdentity identity, Instant created, Semaphore permits) {
            this.identity = identity;
            this.created = created;
            this.lastAccess = created;
            this.permits = permits;
        }
    }
}

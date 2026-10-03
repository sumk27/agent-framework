package com.agentplatform.ephemeral;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory Implementation of EphemeralStateStore for local testing and dev.
 * Provides TTL-aware in-process ephemeral key management.
 */
public class InMemoryEphemeralStateStore implements EphemeralStateStore {

    private record ExpiringEntry(String value, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }

    private final Map<String, ExpiringEntry> cache = new ConcurrentHashMap<>();

    private String sessionKey(String sessionId, String agentName) {
        return "session:" + sessionId + ":agent:" + agentName + ":version";
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        cache.put(key, new ExpiringEntry(value, Instant.now().plus(ttl)));
    }

    @Override
    public Optional<String> get(String key) {
        ExpiringEntry entry = cache.get(key);
        if (entry != null) {
            if (entry.isExpired()) {
                cache.remove(key);
                return Optional.empty();
            }
            return Optional.of(entry.value());
        }
        return Optional.empty();
    }

    @Override
    public synchronized boolean setIfAbsent(String key, String value, Duration ttl) {
        ExpiringEntry existing = cache.get(key);
        if (existing != null && !existing.isExpired()) {
            return false;
        }
        cache.put(key, new ExpiringEntry(value, Instant.now().plus(ttl)));
        return true;
    }

    @Override
    public void delete(String key) {
        cache.remove(key);
    }

    @Override
    public Optional<String> getSessionPinnedVersion(String sessionId, String agentName) {
        return get(sessionKey(sessionId, agentName));
    }

    @Override
    public void pinSessionVersion(String sessionId, String agentName, String version, Duration ttl) {
        set(sessionKey(sessionId, agentName), version, ttl);
    }
}

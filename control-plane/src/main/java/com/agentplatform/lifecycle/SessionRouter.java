package com.agentplatform.lifecycle;

import com.agentplatform.ephemeral.EphemeralStateStore;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intelligent Session Router with In-Flight Session Pinning.
 * Guarantees that active multi-turn sessions remain pinned to the exact AgentSpec version
 * they started on, preventing mid-conversation crashes during live deployments.
 * Backed by Redis Cluster (EphemeralStateStore) with local in-memory fallback.
 */
public class SessionRouter {

    public record SessionLease(
        String sessionId,
        String agentName,
        String pinnedVersion,
        long createdAtMs,
        long lastAccessMs
    ) {}

    private final @Nullable EphemeralStateStore ephemeralStore;
    private final Map<String, SessionLease> localFallback = new ConcurrentHashMap<>();

    public SessionRouter() {
        this(null);
    }

    public SessionRouter(@Nullable EphemeralStateStore ephemeralStore) {
        this.ephemeralStore = ephemeralStore;
    }

    /**
     * Resolves the target agent version for a request.
     * If an existing session is pinned in Redis or memory, returns the pinned version.
     * Otherwise, binds the session to the current active production version.
     */
    public String resolveVersion(String sessionId, String agentName, String activeProdVersion) {
        if (ephemeralStore != null) {
            Optional<String> pinned = ephemeralStore.getSessionPinnedVersion(sessionId, agentName);
            if (pinned.isPresent()) {
                return pinned.get();
            }
            ephemeralStore.pinSessionVersion(sessionId, agentName, activeProdVersion, Duration.ofHours(24));
            return activeProdVersion;
        }

        SessionLease lease = localFallback.computeIfAbsent(sessionId, id -> 
            new SessionLease(id, agentName, activeProdVersion, System.currentTimeMillis(), System.currentTimeMillis())
        );
        return lease.pinnedVersion();
    }

    public Optional<SessionLease> getSession(String sessionId) {
        return Optional.ofNullable(localFallback.get(sessionId));
    }

    public void terminateSession(String sessionId) {
        localFallback.remove(sessionId);
    }

    public int getActiveSessionCount() {
        return localFallback.size();
    }
}

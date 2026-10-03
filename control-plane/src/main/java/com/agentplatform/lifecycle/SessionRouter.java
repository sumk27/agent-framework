package com.agentplatform.lifecycle;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intelligent Session Router with In-Flight Session Pinning.
 * Guarantees that active multi-turn sessions remain pinned to the exact AgentSpec version
 * they started on, preventing mid-conversation crashes during live deployments.
 */
public class SessionRouter {

    public record SessionLease(
        String sessionId,
        String agentName,
        String pinnedVersion,
        long createdAtMs,
        long lastAccessMs
    ) {}

    private final Map<String, SessionLease> activeSessions = new ConcurrentHashMap<>();

    /**
     * Resolves the target agent version for a request.
     * If an existing session is pinned, returns the pinned version.
     * Otherwise, binds the session to the current active production version.
     */
    public String resolveVersion(String sessionId, String agentName, String activeProdVersion) {
        SessionLease lease = activeSessions.computeIfAbsent(sessionId, id -> 
            new SessionLease(id, agentName, activeProdVersion, System.currentTimeMillis(), System.currentTimeMillis())
        );
        return lease.pinnedVersion();
    }

    public Optional<SessionLease> getSession(String sessionId) {
        return Optional.ofNullable(activeSessions.get(sessionId));
    }

    public void terminateSession(String sessionId) {
        activeSessions.remove(sessionId);
    }

    public int getActiveSessionCount() {
        return activeSessions.size();
    }
}

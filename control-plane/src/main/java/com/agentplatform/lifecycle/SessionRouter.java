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

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SessionRouter.class);

    private final @Nullable EphemeralStateStore ephemeralStore;
    private final Map<String, SessionLease> localFallback = new ConcurrentHashMap<>();
    private final Map<String, CanaryTrafficManager> canaryManagers = new ConcurrentHashMap<>();

    public SessionRouter() {
        this(null);
    }

    public SessionRouter(@Nullable EphemeralStateStore ephemeralStore) {
        this.ephemeralStore = ephemeralStore;
    }

    public void setCanary(String agentName, CanaryTrafficManager canary) {
        canary.addTripListener(reason -> {
            log.warn("Canary circuit breaker automatically tripped for agent '{}': {}. Reverting 100% traffic to stable version '{}'",
                agentName, reason, canary.getStableVersion());
        });
        canaryManagers.put(agentName, canary);
    }

    public void removeCanary(String agentName) {
        canaryManagers.remove(agentName);
    }

    public Optional<CanaryTrafficManager> getCanary(String agentName) {
        return Optional.ofNullable(canaryManagers.get(agentName));
    }

    /**
     * Resolves the target agent version for a request.
     * If an existing session is pinned in Redis or memory, returns the pinned version.
     * If a new session and canary traffic routing is active, splits traffic according to canary weight.
     * Otherwise, binds the session to the current active production version.
     */
    public String resolveVersion(String sessionId, String agentName, String activeProdVersion) {
        if (ephemeralStore != null) {
            Optional<String> pinned = ephemeralStore.getSessionPinnedVersion(sessionId, agentName);
            if (pinned.isPresent()) {
                return pinned.get();
            }
            String targetVersion = selectTargetVersion(sessionId, agentName, activeProdVersion);
            ephemeralStore.pinSessionVersion(sessionId, agentName, targetVersion, Duration.ofHours(24));
            return targetVersion;
        }

        SessionLease lease = localFallback.computeIfAbsent(sessionId, id -> {
            String targetVersion = selectTargetVersion(id, agentName, activeProdVersion);
            return new SessionLease(id, agentName, targetVersion, System.currentTimeMillis(), System.currentTimeMillis());
        });
        return lease.pinnedVersion();
    }

    private String selectTargetVersion(String sessionId, String agentName, String activeProdVersion) {
        CanaryTrafficManager canary = canaryManagers.get(agentName);
        if (canary != null && !canary.isCircuitTripped()) {
            double roll = (Math.abs(sessionId.hashCode()) % 1000) / 10.0;
            return canary.selectVersionForNewSession(roll);
        }
        return activeProdVersion;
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

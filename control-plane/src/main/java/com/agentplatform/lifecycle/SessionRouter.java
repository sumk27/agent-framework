package com.agentplatform.lifecycle;

import com.agentplatform.ephemeral.EphemeralStateStore;
import com.agentplatform.repository.AgentRepository;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intelligent Session Router with In-Flight Session Pinning.
 * Guarantees that active multi-turn sessions remain pinned to the exact
 * AgentSpec version
 * they started on, preventing mid-conversation crashes during live deployments.
 * Backed by Redis Cluster (EphemeralStateStore) with local in-memory fallback.
 */
public class SessionRouter {

    public record SessionLease(
            String sessionId,
            String agentName,
            String pinnedVersion,
            long createdAtMs,
            long lastAccessMs) {
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SessionRouter.class);

    private final @Nullable EphemeralStateStore ephemeralStore;
    private final Map<String, SessionLease> localFallback = new ConcurrentHashMap<>();
    private final Map<String, CanaryTrafficManager> canaryManagers = new ConcurrentHashMap<>();
    private final DAGMigrationEvaluator migrationEvaluator = new DAGMigrationEvaluator();

    public SessionRouter() {
        this(null);
    }

    public SessionRouter(@Nullable EphemeralStateStore ephemeralStore) {
        this.ephemeralStore = ephemeralStore;
    }

    public DAGMigrationEvaluator getMigrationEvaluator() {
        return migrationEvaluator;
    }

    public void setCanary(String agentName, CanaryTrafficManager canary) {
        canary.addTripListener(reason -> {
            log.warn(
                    "Canary circuit breaker automatically tripped for agent '{}': {}. Reverting 100% traffic to stable version '{}'",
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
     * Resolves the target agent version for a request considering
     * VersionMigrationPolicy.
     * If an existing session is pinned to an older version and a new active version
     * has been deployed:
     * - PIN_TO_OLD (default): retains the pinned older version until completion.
     * - RESTART_WITH_NEW: re-pins the session to the new active version.
     * - TRANSFER_TO_NEW: re-pins the session to the new active version for live DAG
     * transfer.
     */
    public String resolveVersion(
            String sessionId,
            String agentName,
            String activeProdVersion,
            @Nullable AgentRepository agentRepo) {
        String existingPinned = null;
        if (ephemeralStore != null) {
            existingPinned = ephemeralStore.getSessionPinnedVersion(sessionId, agentName).orElse(null);
        } else {
            SessionLease lease = localFallback.get(sessionId);
            if (lease != null) {
                existingPinned = lease.pinnedVersion();
            }
        }

        if (existingPinned != null) {
            if (existingPinned.equals(activeProdVersion)) {
                return existingPinned;
            }
            // A different version is now active in production! Check migration policy.
            if (agentRepo != null) {
                var newSpecOpt = agentRepo.getSpec("default-tenant", agentName, activeProdVersion);
                if (newSpecOpt.isPresent()) {
                    var policy = newSpecOpt.get().migrationPolicy();
                    if (policy == com.agentplatform.spec.model.VersionMigrationPolicy.RESTART_WITH_NEW ||
                            policy == com.agentplatform.spec.model.VersionMigrationPolicy.TRANSFER_TO_NEW) {
                        pinSession(sessionId, agentName, activeProdVersion);
                        return activeProdVersion;
                    }
                }
            }
            // Default: PIN_TO_OLD (drain session on older version)
            return existingPinned;
        }

        String targetVersion = selectTargetVersion(sessionId, agentName, activeProdVersion);
        pinSession(sessionId, agentName, targetVersion);
        return targetVersion;
    }

    private void pinSession(String sessionId, String agentName, String version) {
        if (ephemeralStore != null) {
            ephemeralStore.pinSessionVersion(sessionId, agentName, version, Duration.ofHours(24));
        }
        localFallback.put(sessionId, new SessionLease(sessionId, agentName, version, System.currentTimeMillis(),
                System.currentTimeMillis()));
    }

    /**
     * Resolves the target agent version for a request (defaults to PIN_TO_OLD on
     * conflict).
     */
    public String resolveVersion(String sessionId, String agentName, String activeProdVersion) {
        return resolveVersion(sessionId, agentName, activeProdVersion, null);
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

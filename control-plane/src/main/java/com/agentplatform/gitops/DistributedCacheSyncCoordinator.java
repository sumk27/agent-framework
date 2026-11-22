package com.agentplatform.gitops;

import com.agentplatform.cluster.RedisClientProvider;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.PlatformStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Distributed Cache Synchronization Coordinator for multi-replica Kubernetes & ECS clusters.
 * Broadcasts GitOps sync events over Redis Pub/Sub topic to eliminate cache drift across pods.
 */
public class DistributedCacheSyncCoordinator {

    private static final Logger log = LoggerFactory.getLogger(DistributedCacheSyncCoordinator.class);
    public static final String SYNC_CHANNEL = "agentplatform:events:cache-sync";

    public record CacheSyncEvent(
        String nodeId,
        String branch,
        String environment,
        String commitSha,
        int agentsLoaded,
        List<String> agentNames,
        long timestamp
    ) {}

    private final String nodeId = UUID.randomUUID().toString().substring(0, 8);
    private final @Nullable RedisClientProvider redisProvider;
    private final PlatformStorage storage;
    private final GitOpsSyncService gitopsService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DistributedCacheSyncCoordinator(
        @Nullable RedisClientProvider redisProvider,
        PlatformStorage storage,
        GitOpsSyncService gitopsService
    ) {
        this.redisProvider = redisProvider;
        this.storage = storage;
        this.gitopsService = gitopsService;
    }

    public String getNodeId() {
        return nodeId;
    }

    /**
     * Broadcasts a cache synchronization event to all cluster nodes over Redis Pub/Sub.
     */
    public void broadcastSync(String branch, String environment, String commitSha, List<String> agentNames) {
        if (redisProvider != null && redisProvider.isConnected()) {
            try {
                CacheSyncEvent event = new CacheSyncEvent(
                    nodeId, branch, environment, commitSha, agentNames.size(), agentNames, Instant.now().toEpochMilli()
                );
                String json = objectMapper.writeValueAsString(event);
                redisProvider.connection().sync().publish(SYNC_CHANNEL, json);
                log.info("Node [{}] published distributed cache sync for {} agents on branch '{}' [{}]",
                    nodeId, agentNames.size(), branch, environment);
            } catch (Exception e) {
                log.warn("Failed to publish distributed sync event: {}", e.getMessage());
            }
        }
    }

    /**
     * Handles an incoming cache sync event from a peer cluster node.
     */
    public void handleRemoteSyncEvent(CacheSyncEvent event) {
        if (nodeId.equals(event.nodeId())) {
            return; // Ignore self-originated events
        }
        log.info("Node [{}] received distributed sync event from peer [{}] for branch '{}' [{}] (commit: {})",
            nodeId, event.nodeId(), event.branch(), event.environment(), event.commitSha());
    }
}

package com.agentplatform.gitops;

import com.agentplatform.cluster.ClusterConfigStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry managing multi-tenant, multi-repository GitOps connections.
 * Synchronizes configurations across cluster nodes using ClusterConfigStore.
 */
public class TenantGitRepoRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantGitRepoRegistry.class);

    private final Map<String, TenantGitRepoConfig> repoCache = new ConcurrentHashMap<>();
    private final @Nullable ClusterConfigStore configStore;
    private final ObjectMapper objectMapper;

    public TenantGitRepoRegistry() {
        this(null);
    }

    public TenantGitRepoRegistry(@Nullable ClusterConfigStore configStore) {
        this.configStore = configStore;
        this.objectMapper = new ObjectMapper();
    }

    private String buildCacheKey(String tenantId, String repoId) {
        return tenantId + "::" + repoId;
    }

    public void registerRepo(TenantGitRepoConfig config) {
        repoCache.put(buildCacheKey(config.tenantId(), config.repoId()), config);

        if (configStore != null) {
            try {
                String json = objectMapper.writeValueAsString(config);
                configStore.set("gitops:repo:" + config.tenantId() + ":" + config.repoId(), json);
                log.info("Propagated tenant Git repo config to cluster store: tenant={}, repo={}", config.tenantId(), config.repoId());
            } catch (Exception e) {
                log.warn("Failed to propagate tenant Git repo config to cluster store: {}", e.getMessage());
            }
        }
    }

    public Optional<TenantGitRepoConfig> getRepo(String tenantId, String repoId) {
        TenantGitRepoConfig cached = repoCache.get(buildCacheKey(tenantId, repoId));
        if (cached != null) {
            return Optional.of(cached);
        }

        if (configStore != null) {
            Optional<String> val = configStore.get("gitops:repo:" + tenantId + ":" + repoId);
            if (val.isPresent()) {
                try {
                    TenantGitRepoConfig cfg = objectMapper.readValue(val.get(), TenantGitRepoConfig.class);
                    repoCache.put(buildCacheKey(tenantId, repoId), cfg);
                    return Optional.of(cfg);
                } catch (Exception e) {
                    log.warn("Failed to deserialize tenant Git repo config from cluster store: {}", e.getMessage());
                }
            }
        }

        return Optional.empty();
    }

    public List<TenantGitRepoConfig> listReposForTenant(String tenantId) {
        String prefix = tenantId + "::";
        return repoCache.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .toList();
    }

    public List<TenantGitRepoConfig> listAllRepos() {
        return List.copyOf(repoCache.values());
    }

    public void deleteRepo(String tenantId, String repoId) {
        repoCache.remove(buildCacheKey(tenantId, repoId));
        if (configStore != null) {
            configStore.delete("gitops:repo:" + tenantId + ":" + repoId);
        }
    }
}

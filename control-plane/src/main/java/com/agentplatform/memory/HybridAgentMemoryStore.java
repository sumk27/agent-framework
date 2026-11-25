package com.agentplatform.memory;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Hybrid Storage Engine coordinating fast distributed Redis reads/writes
 * with durable fallback persistence.
 */
public class HybridAgentMemoryStore implements AgentMemoryStore {

    private final AgentMemoryStore primaryFastStore;
    private final AgentMemoryStore durableStore;

    public HybridAgentMemoryStore(AgentMemoryStore primaryFastStore, AgentMemoryStore durableStore) {
        this.primaryFastStore = primaryFastStore;
        this.durableStore = durableStore;
    }

    @Override
    public Optional<MemoryRecord> get(String tenantId, String memoryKey) {
        Optional<MemoryRecord> fast = primaryFastStore.get(tenantId, memoryKey);
        if (fast.isPresent()) {
            return fast;
        }
        Optional<MemoryRecord> durable = durableStore.get(tenantId, memoryKey);
        durable.ifPresent(record -> primaryFastStore.set(tenantId, memoryKey, record.state(), record.ttlSeconds(), record.updatedByRunId()));
        return durable;
    }

    @Override
    public void set(String tenantId, String memoryKey, Map<String, Object> state, long ttlSeconds, @Nullable String updatedByRunId) {
        primaryFastStore.set(tenantId, memoryKey, state, ttlSeconds, updatedByRunId);
        durableStore.set(tenantId, memoryKey, state, ttlSeconds, updatedByRunId);
    }

    @Override
    public void appendSnapshot(String tenantId, String memoryKey, String runId, Map<String, Object> state, int maxSnapshots) {
        primaryFastStore.appendSnapshot(tenantId, memoryKey, runId, state, maxSnapshots);
        durableStore.appendSnapshot(tenantId, memoryKey, runId, state, maxSnapshots);
    }

    @Override
    public List<MemorySnapshotRecord> getHistory(String tenantId, String memoryKey, int limit) {
        List<MemorySnapshotRecord> fast = primaryFastStore.getHistory(tenantId, memoryKey, limit);
        if (!fast.isEmpty()) {
            return fast;
        }
        return durableStore.getHistory(tenantId, memoryKey, limit);
    }

    @Override
    public void delete(String tenantId, String memoryKey) {
        primaryFastStore.delete(tenantId, memoryKey);
        durableStore.delete(tenantId, memoryKey);
    }
}

package com.agentplatform.memory;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe In-Memory implementation of AgentMemoryStore.
 * Used for zero-infrastructure local runs and automated tests.
 */
public class InMemoryAgentMemoryStore implements AgentMemoryStore {

    private final Map<String, MemoryRecord> liveState = new ConcurrentHashMap<>();
    private final Map<String, List<MemorySnapshotRecord>> history = new ConcurrentHashMap<>();

    private String compoundKey(String tenantId, String memoryKey) {
        String cleanTenant = (tenantId == null || tenantId.isBlank()) ? "default-tenant" : tenantId.trim();
        String cleanKey = (memoryKey == null || memoryKey.isBlank()) ? "default" : memoryKey.trim();
        return cleanTenant + "::" + cleanKey;
    }

    @Override
    public Optional<MemoryRecord> get(String tenantId, String memoryKey) {
        String key = compoundKey(tenantId, memoryKey);
        MemoryRecord record = liveState.get(key);
        if (record == null) {
            return Optional.empty();
        }
        return Optional.of(record);
    }

    @Override
    public void set(String tenantId, String memoryKey, Map<String, Object> state, long ttlSeconds, @Nullable String updatedByRunId) {
        String key = compoundKey(tenantId, memoryKey);
        MemoryRecord record = new MemoryRecord(
            memoryKey,
            tenantId != null ? tenantId : "default-tenant",
            Map.copyOf(state),
            Instant.now(),
            updatedByRunId,
            ttlSeconds
        );
        liveState.put(key, record);
    }

    @Override
    public void appendSnapshot(String tenantId, String memoryKey, String runId, Map<String, Object> state, int maxSnapshots) {
        String key = compoundKey(tenantId, memoryKey);
        MemorySnapshotRecord snapshot = new MemorySnapshotRecord(
            memoryKey,
            runId,
            Map.copyOf(state),
            Instant.now()
        );
        history.compute(key, (k, list) -> {
            List<MemorySnapshotRecord> snapshots = (list == null) ? new ArrayList<>() : new ArrayList<>(list);
            snapshots.add(0, snapshot); // Prepend so newest is first
            if (snapshots.size() > maxSnapshots) {
                return new ArrayList<>(snapshots.subList(0, maxSnapshots));
            }
            return snapshots;
        });
    }

    @Override
    public List<MemorySnapshotRecord> getHistory(String tenantId, String memoryKey, int limit) {
        String key = compoundKey(tenantId, memoryKey);
        List<MemorySnapshotRecord> snapshots = history.getOrDefault(key, List.of());
        int bound = Math.min(snapshots.size(), Math.max(1, limit));
        return List.copyOf(snapshots.subList(0, bound));
    }

    @Override
    public void delete(String tenantId, String memoryKey) {
        String key = compoundKey(tenantId, memoryKey);
        liveState.remove(key);
        history.remove(key);
    }
}

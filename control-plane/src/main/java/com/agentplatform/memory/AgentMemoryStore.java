package com.agentplatform.memory;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pluggable Storage Engine for Agent Private and Shared Memory.
 * Guarantees cryptographic tenant isolation and supports TTL-driven fast caching
 * alongside append-only historical snapshot logging.
 */
public interface AgentMemoryStore {

    /**
     * Retrieves the latest active memory document for a key within a tenant.
     */
    Optional<MemoryRecord> get(String tenantId, String memoryKey);

    /**
     * Saves or updates the latest active memory document.
     */
    void set(String tenantId, String memoryKey, Map<String, Object> state, long ttlSeconds, @Nullable String updatedByRunId);

    /**
     * Appends an immutable run-level snapshot for auditing.
     */
    void appendSnapshot(String tenantId, String memoryKey, String runId, Map<String, Object> state, int maxSnapshots);

    /**
     * Retrieves the chronological history of run snapshots (newest first).
     */
    List<MemorySnapshotRecord> getHistory(String tenantId, String memoryKey, int limit);

    /**
     * Deletes active memory and history for a key.
     */
    void delete(String tenantId, String memoryKey);
}

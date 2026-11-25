package com.agentplatform.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;

/**
 * High-performance Redis implementation of AgentMemoryStore.
 * Enforces key hierarchies:
 *   Live state: "tenant:{tenantId}:memory:{key}:latest"
 *   Snapshot list: "tenant:{tenantId}:memory:{key}:history"
 */
public class RedisAgentMemoryStore implements AgentMemoryStore {

    private static final Logger log = LoggerFactory.getLogger(RedisAgentMemoryStore.class);

    private final StatefulRedisConnection<String, String> connection;
    private final RedisCommands<String, String> syncCommands;
    private final ObjectMapper mapper;

    public RedisAgentMemoryStore(StatefulRedisConnection<String, String> connection) {
        this(connection, new ObjectMapper().registerModule(new JavaTimeModule()));
    }

    public RedisAgentMemoryStore(StatefulRedisConnection<String, String> connection, ObjectMapper mapper) {
        this.connection = connection;
        this.syncCommands = connection.sync();
        this.mapper = mapper;
    }

    private String stateKey(String tenantId, String memoryKey) {
        String cleanTenant = (tenantId == null || tenantId.isBlank()) ? "default-tenant" : tenantId.trim();
        String cleanKey = (memoryKey == null || memoryKey.isBlank()) ? "default" : memoryKey.trim();
        return "tenant:" + cleanTenant + ":memory:" + cleanKey + ":latest";
    }

    private String historyKey(String tenantId, String memoryKey) {
        String cleanTenant = (tenantId == null || tenantId.isBlank()) ? "default-tenant" : tenantId.trim();
        String cleanKey = (memoryKey == null || memoryKey.isBlank()) ? "default" : memoryKey.trim();
        return "tenant:" + cleanTenant + ":memory:" + cleanKey + ":history";
    }

    @Override
    public Optional<MemoryRecord> get(String tenantId, String memoryKey) {
        try {
            String raw = syncCommands.get(stateKey(tenantId, memoryKey));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            MemoryRecord record = mapper.readValue(raw, MemoryRecord.class);
            return Optional.of(record);
        } catch (Exception e) {
            log.warn("Failed to get memory key '{}' from Redis: {}", memoryKey, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void set(String tenantId, String memoryKey, Map<String, Object> state, long ttlSeconds, @Nullable String updatedByRunId) {
        try {
            MemoryRecord record = new MemoryRecord(
                memoryKey,
                tenantId != null ? tenantId : "default-tenant",
                Map.copyOf(state),
                Instant.now(),
                updatedByRunId,
                ttlSeconds
            );
            String json = mapper.writeValueAsString(record);
            String key = stateKey(tenantId, memoryKey);
            if (ttlSeconds > 0) {
                syncCommands.set(key, json, SetArgs.Builder.ex(ttlSeconds));
            } else {
                syncCommands.set(key, json);
            }
        } catch (Exception e) {
            log.warn("Failed to set memory key '{}' in Redis: {}", memoryKey, e.getMessage());
        }
    }

    @Override
    public void appendSnapshot(String tenantId, String memoryKey, String runId, Map<String, Object> state, int maxSnapshots) {
        try {
            MemorySnapshotRecord snapshot = new MemorySnapshotRecord(
                memoryKey,
                runId,
                Map.copyOf(state),
                Instant.now()
            );
            String json = mapper.writeValueAsString(snapshot);
            String key = historyKey(tenantId, memoryKey);
            syncCommands.lpush(key, json);
            if (maxSnapshots > 0) {
                syncCommands.ltrim(key, 0, maxSnapshots - 1);
            }
        } catch (Exception e) {
            log.warn("Failed to append snapshot for key '{}' in Redis: {}", memoryKey, e.getMessage());
        }
    }

    @Override
    public List<MemorySnapshotRecord> getHistory(String tenantId, String memoryKey, int limit) {
        try {
            String key = historyKey(tenantId, memoryKey);
            int bound = Math.max(0, limit - 1);
            List<String> rawList = syncCommands.lrange(key, 0, bound);
            if (rawList == null || rawList.isEmpty()) {
                return List.of();
            }
            List<MemorySnapshotRecord> snapshots = new ArrayList<>();
            for (String raw : rawList) {
                snapshots.add(mapper.readValue(raw, MemorySnapshotRecord.class));
            }
            return Collections.unmodifiableList(snapshots);
        } catch (Exception e) {
            log.warn("Failed to get history for key '{}' from Redis: {}", memoryKey, e.getMessage());
            return List.of();
        }
    }

    @Override
    public void delete(String tenantId, String memoryKey) {
        try {
            syncCommands.del(stateKey(tenantId, memoryKey), historyKey(tenantId, memoryKey));
        } catch (Exception e) {
            log.warn("Failed to delete memory key '{}' from Redis: {}", memoryKey, e.getMessage());
        }
    }
}

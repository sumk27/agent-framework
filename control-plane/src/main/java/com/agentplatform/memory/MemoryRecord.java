package com.agentplatform.memory;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;

/**
 * Live, active memory document for an agent or shared blackboard.
 */
public record MemoryRecord(
    @JsonProperty("key")
    String key,

    @JsonProperty("tenantId")
    String tenantId,

    @JsonProperty("state")
    Map<String, Object> state,

    @JsonProperty("updatedAt")
    Instant updatedAt,

    @JsonProperty("updatedByRunId")
    @Nullable
    String updatedByRunId,

    @JsonProperty("ttlSeconds")
    long ttlSeconds
) {
    public MemoryRecord {
        state = state == null ? Map.of() : Map.copyOf(state);
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }
}

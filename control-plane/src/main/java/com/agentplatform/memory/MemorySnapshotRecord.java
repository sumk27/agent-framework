package com.agentplatform.memory;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Map;

/**
 * Historical run-level state snapshot for auditing and time-series replay.
 */
public record MemorySnapshotRecord(
    @JsonProperty("key")
    String key,

    @JsonProperty("runId")
    String runId,

    @JsonProperty("state")
    Map<String, Object> state,

    @JsonProperty("recordedAt")
    Instant recordedAt
) {
    public MemorySnapshotRecord {
        state = state == null ? Map.of() : Map.copyOf(state);
        recordedAt = recordedAt == null ? Instant.now() : recordedAt;
    }
}

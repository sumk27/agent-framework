package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Storage and Durability Configuration for Agent Memory.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MemoryStorageConfig(
    @JsonProperty("durable")
    boolean durable,

    @JsonProperty("ttlSeconds")
    long ttlSeconds,

    @JsonProperty("saveHistory")
    boolean saveHistory,

    @JsonProperty("maxSnapshots")
    int maxSnapshots
) {
    public MemoryStorageConfig {
        ttlSeconds = ttlSeconds <= 0 ? 604800L : ttlSeconds; // Default 7 days
        maxSnapshots = maxSnapshots <= 0 ? 50 : Math.min(maxSnapshots, 500);
    }

    public static MemoryStorageConfig defaultFast() {
        return new MemoryStorageConfig(false, 604800L, false, 50);
    }

    public static MemoryStorageConfig defaultDurable() {
        return new MemoryStorageConfig(true, 604800L, true, 50);
    }
}

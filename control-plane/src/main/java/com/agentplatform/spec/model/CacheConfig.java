package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Spec-driven caching configuration (exact prefix vs semantic).
 */
public record CacheConfig(
    boolean enabled,
    String strategy,
    
    @JsonProperty("ttlSeconds")
    int ttlSeconds,
    
    @JsonProperty("similarityThreshold")
    double similarityThreshold
) {
    public CacheConfig {
        strategy = (strategy == null || strategy.isBlank()) ? "exact_prefix" : strategy.toLowerCase();
        ttlSeconds = ttlSeconds <= 0 ? 3600 : ttlSeconds;
        similarityThreshold = similarityThreshold <= 0.0 ? 0.92 : similarityThreshold;
    }

    public static CacheConfig defaultDisabled() {
        return new CacheConfig(false, "exact_prefix", 3600, 0.92);
    }
}

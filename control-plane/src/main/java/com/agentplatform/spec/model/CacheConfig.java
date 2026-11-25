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
    double similarityThreshold,

    @JsonProperty("policy")
    String policy
) {
    public CacheConfig {
        strategy = (strategy == null || strategy.isBlank()) ? "exact_prefix" : strategy.toLowerCase();
        ttlSeconds = ttlSeconds <= 0 ? 300 : ttlSeconds;
        similarityThreshold = similarityThreshold <= 0.0 ? 0.92 : similarityThreshold;
        policy = (policy == null || policy.isBlank()) ? "AUTO" : policy.toUpperCase();
    }

    public CacheConfig(boolean enabled, String strategy, int ttlSeconds, double similarityThreshold) {
        this(enabled, strategy, ttlSeconds, similarityThreshold, "AUTO");
    }

    public static CacheConfig defaultDisabled() {
        return new CacheConfig(false, "exact_prefix", 300, 0.92, "AUTO");
    }
}

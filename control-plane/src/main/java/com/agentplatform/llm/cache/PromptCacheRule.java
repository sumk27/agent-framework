package com.agentplatform.llm.cache;

import org.jspecify.annotations.Nullable;

/**
 * Immutable rule governing prompt caching economics, protocol headers, and thresholds.
 */
public record PromptCacheRule(
    int minTokens,
    int ttlSeconds,
    int slidingWindowSeconds,
    int burstThresholdCount,
    double writeCostMultiplier,
    double readCostMultiplier,
    boolean supportsPromptCache,
    boolean supportsToolCaching,
    @Nullable String headerName,
    @Nullable String headerValue
) {
    public static PromptCacheRule defaultRule() {
        return new PromptCacheRule(
            1024,
            300,
            300,
            2,
            1.25,
            0.10,
            true,
            true,
            "anthropic-beta",
            "prompt-caching-2024-07-31"
        );
    }

    public static PromptCacheRule unsupported() {
        return new PromptCacheRule(
            0,
            0,
            300,
            2,
            1.0,
            1.0,
            false,
            false,
            null,
            null
        );
    }

    public PromptCacheRule mergeWith(@Nullable PromptCacheRule override) {
        if (override == null) return this;
        return new PromptCacheRule(
            override.minTokens > 0 ? override.minTokens : this.minTokens,
            override.ttlSeconds > 0 ? override.ttlSeconds : this.ttlSeconds,
            override.slidingWindowSeconds > 0 ? override.slidingWindowSeconds : this.slidingWindowSeconds,
            override.burstThresholdCount > 0 ? override.burstThresholdCount : this.burstThresholdCount,
            override.writeCostMultiplier > 0.0 ? override.writeCostMultiplier : this.writeCostMultiplier,
            override.readCostMultiplier > 0.0 ? override.readCostMultiplier : this.readCostMultiplier,
            override.supportsPromptCache,
            override.supportsToolCaching,
            override.headerName != null ? override.headerName : this.headerName,
            override.headerValue != null ? override.headerValue : this.headerValue
        );
    }
}

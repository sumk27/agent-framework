package com.agentplatform.llm.cache;

import org.jspecify.annotations.Nullable;

/**
 * Immutable rule governing prompt caching economics, protocol headers, strategy, and thresholds.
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
    @Nullable String headerValue,
    CacheStrategy strategy,
    TtlMode ttlMode,
    double storageCostPerMillionPerHour,
    double baseInputCostPerMillion
) {
    /**
     * Backward-compatible 10-parameter constructor.
     */
    public PromptCacheRule(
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
        this(
            minTokens,
            ttlSeconds,
            slidingWindowSeconds,
            burstThresholdCount,
            writeCostMultiplier,
            readCostMultiplier,
            supportsPromptCache,
            supportsToolCaching,
            headerName,
            headerValue,
            !supportsPromptCache ? CacheStrategy.UNSUPPORTED :
                (writeCostMultiplier > 1.0 ? CacheStrategy.WRITE_PENALTY_AVERSION : CacheStrategy.GREEDY_ZERO_RISK),
            !supportsPromptCache ? TtlMode.NONE :
                (writeCostMultiplier > 1.0 ? TtlMode.FIXED_ROLLING : TtlMode.IMPLICIT_SERVER),
            0.0,
            0.0
        );
    }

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
            "prompt-caching-2024-07-31",
            CacheStrategy.WRITE_PENALTY_AVERSION,
            TtlMode.FIXED_ROLLING,
            0.0,
            3.00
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
            null,
            CacheStrategy.UNSUPPORTED,
            TtlMode.NONE,
            0.0,
            0.0
        );
    }

    /**
     * Calculates the minimum runs per hour needed to break even against ongoing hourly storage charges.
     * Returns 0.0 if storage is free.
     */
    public double calculateHourlyBreakEven() {
        if (storageCostPerMillionPerHour <= 0.0 || baseInputCostPerMillion <= 0.0) {
            return 0.0;
        }
        double savingsMultiplier = Math.max(0.0, 1.0 - readCostMultiplier);
        double savingsPerHitPerMillion = baseInputCostPerMillion * savingsMultiplier;
        if (savingsPerHitPerMillion <= 0.0) {
            return Double.MAX_VALUE;
        }
        return storageCostPerMillionPerHour / savingsPerHitPerMillion;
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
            override.headerValue != null ? override.headerValue : this.headerValue,
            override.strategy != null ? override.strategy : this.strategy,
            override.ttlMode != null ? override.ttlMode : this.ttlMode,
            override.storageCostPerMillionPerHour > 0.0 ? override.storageCostPerMillionPerHour : this.storageCostPerMillionPerHour,
            override.baseInputCostPerMillion > 0.0 ? override.baseInputCostPerMillion : this.baseInputCostPerMillion
        );
    }
}

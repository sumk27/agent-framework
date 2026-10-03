package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Spec-driven conversation compaction configuration.
 */
public record CompactionConfig(
    boolean enabled,
    String strategy,
    
    @JsonProperty("maxTurns")
    int maxTurns,
    
    @JsonProperty("targetTokens")
    int targetTokens,
    
    @JsonProperty("summaryModelClass")
    String summaryModelClass,
    
    @JsonProperty("immutableAnchors")
    List<String> immutableAnchors
) {
    public CompactionConfig {
        strategy = (strategy == null || strategy.isBlank()) ? "rolling_summary" : strategy.toLowerCase();
        maxTurns = maxTurns <= 0 ? 10 : maxTurns;
        targetTokens = targetTokens <= 0 ? 4000 : targetTokens;
        immutableAnchors = immutableAnchors == null ? List.of() : List.copyOf(immutableAnchors);
    }

    public static CompactionConfig defaultDisabled() {
        return new CompactionConfig(false, "rolling_summary", 10, 4000, null, List.of());
    }
}

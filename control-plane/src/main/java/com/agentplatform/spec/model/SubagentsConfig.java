package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Configuration for subagents and child workflows.
 * Controls maximum delegation depth and RBAC target whitelist.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SubagentsConfig(
    @JsonProperty("maxDepth")
    @Nullable
    Integer maxDepth,

    @JsonProperty("allowed")
    List<String> allowed
) {
    public SubagentsConfig {
        allowed = allowed == null ? List.of() : List.copyOf(allowed);
        maxDepth = (maxDepth == null || maxDepth <= 0) ? 3 : maxDepth;
    }

    public static SubagentsConfig defaultLimits() {
        return new SubagentsConfig(3, List.of());
    }

    public static SubagentsConfig of(int maxDepth, List<String> allowed) {
        return new SubagentsConfig(maxDepth, allowed);
    }
}

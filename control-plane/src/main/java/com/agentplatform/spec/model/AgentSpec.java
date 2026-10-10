package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Universal Single Source of Truth for an AI Agent.
 * Completely declarative, version-controlled in Git, and portable.
 */
public record AgentSpec(
    @JsonProperty("apiVersion")
    String apiVersion,
    
    String kind,
    
    @NotNull
    @Valid
    MetadataDef metadata,
    
    @Valid
    RBACConfig rbac,
    
    @JsonProperty("modelClasses")
    Map<String, @Valid ModelClassDef> modelClasses,
    
    List<@Valid StepDef> steps,
    
    @Valid
    CacheConfig caching,
    
    @Valid
    CompactionConfig compaction,
    
    @Valid
    ToolCollectionDef tools,
    
    @Valid
    VerificationConfig verification,
    
    @Valid
    TelemetryConfig telemetry,

    @Valid
    HooksConfig hooks
) {
    public AgentSpec {
        apiVersion = (apiVersion == null || apiVersion.isBlank()) ? "agentplatform.io/v1alpha1" : apiVersion;
        kind = (kind == null || kind.isBlank()) ? "AgentSpec" : kind;
        rbac = rbac == null ? RBACConfig.defaultOpen() : rbac;
        modelClasses = modelClasses == null ? Map.of() : Map.copyOf(modelClasses);
        steps = steps == null ? List.of() : List.copyOf(steps);
        caching = caching == null ? CacheConfig.defaultDisabled() : caching;
        compaction = compaction == null ? CompactionConfig.defaultDisabled() : compaction;
        tools = tools == null ? ToolCollectionDef.empty() : tools;
        verification = verification == null ? VerificationConfig.empty() : verification;
        telemetry = telemetry == null ? TelemetryConfig.defaultEnabled() : telemetry;
        hooks = hooks == null ? HooksConfig.empty() : hooks;
    }
}

package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Universal Single Source of Truth for an AI Agent.
 * Completely declarative, version-controlled in Git, and portable.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentSpec(
    @JsonProperty("apiVersion")
    String apiVersion,
    
    String kind,
    
    @NotNull
    @Valid
    MetadataDef metadata,

    @JsonProperty("instructions")
    @Nullable
    String instructions,

    @JsonProperty("inputSchema")
    @Nullable
    Map<String, Object> inputSchema,
    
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
    HooksConfig hooks,

    @Valid
    ScheduleConfig schedule,

    @JsonProperty("executionMode")
    @Nullable
    String executionMode,

    @JsonProperty("memory")
    @Valid
    MemoryConfig memory,

    @JsonProperty("notifications")
    @Valid
    NotificationConfig notifications,

    @JsonProperty("subagents")
    @Nullable
    SubagentsConfig subagents,

    @JsonProperty("maxStepTransitions")
    @Nullable
    Integer maxStepTransitions,

    @JsonProperty("triggers")
    @Nullable
    List<TriggerDef> triggers,

    @JsonProperty("sinks")
    @Nullable
    List<SinkDef> sinks
) {
    public AgentSpec(
        String apiVersion,
        String kind,
        MetadataDef metadata,
        @Nullable String instructions,
        @Nullable Map<String, Object> inputSchema,
        RBACConfig rbac,
        Map<String, ModelClassDef> modelClasses,
        List<StepDef> steps,
        CacheConfig caching,
        CompactionConfig compaction,
        ToolCollectionDef tools,
        VerificationConfig verification,
        TelemetryConfig telemetry,
        HooksConfig hooks,
        ScheduleConfig schedule,
        @Nullable String executionMode,
        MemoryConfig memory,
        NotificationConfig notifications
    ) {
        this(apiVersion, kind, metadata, instructions, inputSchema, rbac, modelClasses, steps, caching, compaction, tools, verification, telemetry, hooks, schedule, executionMode, memory, notifications, SubagentsConfig.defaultLimits(), 30, List.of(), List.of());
    }

    public AgentSpec(
        String apiVersion,
        String kind,
        MetadataDef metadata,
        @Nullable String instructions,
        @Nullable Map<String, Object> inputSchema,
        RBACConfig rbac,
        Map<String, ModelClassDef> modelClasses,
        List<StepDef> steps,
        CacheConfig caching,
        CompactionConfig compaction,
        ToolCollectionDef tools,
        VerificationConfig verification,
        TelemetryConfig telemetry,
        HooksConfig hooks,
        ScheduleConfig schedule,
        @Nullable String executionMode,
        MemoryConfig memory
    ) {
        this(apiVersion, kind, metadata, instructions, inputSchema, rbac, modelClasses, steps, caching, compaction, tools, verification, telemetry, hooks, schedule, executionMode, memory, NotificationConfig.empty());
    }

    public AgentSpec(
        String apiVersion,
        String kind,
        MetadataDef metadata,
        @Nullable String instructions,
        @Nullable Map<String, Object> inputSchema,
        RBACConfig rbac,
        Map<String, ModelClassDef> modelClasses,
        List<StepDef> steps,
        CacheConfig caching,
        CompactionConfig compaction,
        ToolCollectionDef tools,
        VerificationConfig verification,
        TelemetryConfig telemetry,
        HooksConfig hooks,
        ScheduleConfig schedule,
        @Nullable String executionMode
    ) {
        this(apiVersion, kind, metadata, instructions, inputSchema, rbac, modelClasses, steps, caching, compaction, tools, verification, telemetry, hooks, schedule, executionMode, MemoryConfig.disabled());
    }

    public AgentSpec(
        String apiVersion,
        String kind,
        MetadataDef metadata,
        @Nullable String instructions,
        @Nullable Map<String, Object> inputSchema,
        RBACConfig rbac,
        Map<String, ModelClassDef> modelClasses,
        List<StepDef> steps,
        CacheConfig caching,
        CompactionConfig compaction,
        ToolCollectionDef tools,
        VerificationConfig verification,
        TelemetryConfig telemetry,
        HooksConfig hooks,
        ScheduleConfig schedule
    ) {
        this(apiVersion, kind, metadata, instructions, inputSchema, rbac, modelClasses, steps, caching, compaction, tools, verification, telemetry, hooks, schedule, "tool_calling", MemoryConfig.disabled());
    }

    public AgentSpec(
        String apiVersion,
        String kind,
        MetadataDef metadata,
        RBACConfig rbac,
        Map<String, ModelClassDef> modelClasses,
        List<StepDef> steps,
        CacheConfig caching,
        CompactionConfig compaction,
        ToolCollectionDef tools,
        VerificationConfig verification,
        TelemetryConfig telemetry,
        HooksConfig hooks,
        ScheduleConfig schedule
    ) {
        this(apiVersion, kind, metadata, null, null, rbac, modelClasses, steps, caching, compaction, tools, verification, telemetry, hooks, schedule, "tool_calling", MemoryConfig.disabled());
    }

    public AgentSpec {
        apiVersion = (apiVersion == null || apiVersion.isBlank()) ? "agentplatform.io/v1alpha1" : apiVersion;
        kind = (kind == null || kind.isBlank()) ? "AgentSpec" : kind;
        inputSchema = inputSchema == null ? null : Map.copyOf(inputSchema);
        rbac = rbac == null ? RBACConfig.defaultOpen() : rbac;
        modelClasses = modelClasses == null ? Map.of() : Map.copyOf(modelClasses);
        steps = steps == null ? List.of() : List.copyOf(steps);
        caching = caching == null ? CacheConfig.defaultDisabled() : caching;
        compaction = compaction == null ? CompactionConfig.defaultDisabled() : compaction;
        tools = tools == null ? ToolCollectionDef.empty() : tools;
        verification = verification == null ? VerificationConfig.empty() : verification;
        telemetry = telemetry == null ? TelemetryConfig.defaultEnabled() : telemetry;
        hooks = hooks == null ? HooksConfig.empty() : hooks;
        schedule = schedule == null ? ScheduleConfig.empty() : schedule;
        executionMode = (executionMode == null || executionMode.isBlank()) ? "tool_calling" : executionMode;
        memory = memory == null ? MemoryConfig.disabled() : memory;
        notifications = notifications == null ? NotificationConfig.empty() : notifications;
        subagents = subagents == null ? SubagentsConfig.defaultLimits() : subagents;
        maxStepTransitions = (maxStepTransitions == null || maxStepTransitions <= 0) ? 30 : maxStepTransitions;
        triggers = triggers == null ? List.of() : List.copyOf(triggers);
        sinks = sinks == null ? List.of() : List.copyOf(sinks);
    }

    @JsonIgnore
    public boolean isCodeMode() {
        return "code_mode".equalsIgnoreCase(executionMode);
    }

    @JsonIgnore
    public boolean isToolCalling() {
        return !isCodeMode();
    }

    @JsonIgnore
    public VersionMigrationPolicy migrationPolicy() {
        return metadata.effectiveMigrationPolicy();
    }
}

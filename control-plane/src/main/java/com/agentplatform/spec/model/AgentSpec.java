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
    List<SinkDef> sinks,

    @JsonProperty("skills")
    @Nullable
    List<String> skills
) {
    public AgentSpec(MetadataDef metadata, Map<String, ModelClassDef> modelClasses, List<StepDef> steps) {
        this(
            "agentplatform.io/v1alpha1", "AgentSpec", metadata, null, null,
            RBACConfig.defaultOpen(), modelClasses, steps,
            CacheConfig.defaultDisabled(), CompactionConfig.defaultDisabled(),
            ToolCollectionDef.empty(), VerificationConfig.empty(),
            TelemetryConfig.defaultEnabled(), HooksConfig.empty(), ScheduleConfig.empty(),
            "tool_calling", MemoryConfig.disabled(), NotificationConfig.empty(),
            SubagentsConfig.defaultLimits(), 30, List.of(), List.of(), List.of()
        );
    }

    public static Builder builder(MetadataDef metadata) {
        return new Builder(metadata);
    }

    public Builder toBuilder() {
        return new Builder(metadata)
            .apiVersion(apiVersion)
            .kind(kind)
            .instructions(instructions)
            .inputSchema(inputSchema)
            .rbac(rbac)
            .modelClasses(modelClasses)
            .steps(steps)
            .caching(caching)
            .compaction(compaction)
            .tools(tools)
            .verification(verification)
            .telemetry(telemetry)
            .hooks(hooks)
            .schedule(schedule)
            .executionMode(executionMode)
            .memory(memory)
            .notifications(notifications)
            .subagents(subagents)
            .maxStepTransitions(maxStepTransitions)
            .triggers(triggers)
            .sinks(sinks)
            .skills(skills);
    }

    public static class Builder {
        private String apiVersion = "agentplatform.io/v1alpha1";
        private String kind = "AgentSpec";
        private MetadataDef metadata;
        private @Nullable String instructions;
        private @Nullable Map<String, Object> inputSchema;
        private RBACConfig rbac = RBACConfig.defaultOpen();
        private Map<String, ModelClassDef> modelClasses = Map.of();
        private List<StepDef> steps = List.of();
        private CacheConfig caching = CacheConfig.defaultDisabled();
        private CompactionConfig compaction = CompactionConfig.defaultDisabled();
        private ToolCollectionDef tools = ToolCollectionDef.empty();
        private VerificationConfig verification = VerificationConfig.empty();
        private TelemetryConfig telemetry = TelemetryConfig.defaultEnabled();
        private HooksConfig hooks = HooksConfig.empty();
        private ScheduleConfig schedule = ScheduleConfig.empty();
        private String executionMode = "tool_calling";
        private MemoryConfig memory = MemoryConfig.disabled();
        private NotificationConfig notifications = NotificationConfig.empty();
        private SubagentsConfig subagents = SubagentsConfig.defaultLimits();
        private int maxStepTransitions = 30;
        private List<TriggerDef> triggers = List.of();
        private List<SinkDef> sinks = List.of();
        private List<String> skills = List.of();

        public Builder(MetadataDef metadata) {
            this.metadata = metadata;
        }

        public Builder apiVersion(String apiVersion) { this.apiVersion = apiVersion; return this; }
        public Builder kind(String kind) { this.kind = kind; return this; }
        public Builder metadata(MetadataDef metadata) { this.metadata = metadata; return this; }
        public Builder instructions(@Nullable String instructions) { this.instructions = instructions; return this; }
        public Builder inputSchema(@Nullable Map<String, Object> inputSchema) { this.inputSchema = inputSchema; return this; }
        public Builder rbac(RBACConfig rbac) { this.rbac = rbac; return this; }
        public Builder modelClasses(Map<String, ModelClassDef> modelClasses) { this.modelClasses = modelClasses; return this; }
        public Builder steps(List<StepDef> steps) { this.steps = steps; return this; }
        public Builder caching(CacheConfig caching) { this.caching = caching; return this; }
        public Builder compaction(CompactionConfig compaction) { this.compaction = compaction; return this; }
        public Builder tools(ToolCollectionDef tools) { this.tools = tools; return this; }
        public Builder verification(VerificationConfig verification) { this.verification = verification; return this; }
        public Builder telemetry(TelemetryConfig telemetry) { this.telemetry = telemetry; return this; }
        public Builder hooks(HooksConfig hooks) { this.hooks = hooks; return this; }
        public Builder schedule(ScheduleConfig schedule) { this.schedule = schedule; return this; }
        public Builder executionMode(String executionMode) { this.executionMode = executionMode; return this; }
        public Builder memory(MemoryConfig memory) { this.memory = memory; return this; }
        public Builder notifications(NotificationConfig notifications) { this.notifications = notifications; return this; }
        public Builder subagents(SubagentsConfig subagents) { this.subagents = subagents; return this; }
        public Builder maxStepTransitions(int maxStepTransitions) { this.maxStepTransitions = maxStepTransitions; return this; }
        public Builder triggers(List<TriggerDef> triggers) { this.triggers = triggers; return this; }
        public Builder sinks(List<SinkDef> sinks) { this.sinks = sinks; return this; }
        public Builder skills(List<String> skills) { this.skills = skills; return this; }

        public AgentSpec build() {
            return new AgentSpec(
                apiVersion, kind, metadata, instructions, inputSchema, rbac,
                modelClasses, steps, caching, compaction, tools, verification,
                telemetry, hooks, schedule, executionMode, memory, notifications,
                subagents, maxStepTransitions, triggers, sinks, skills
            );
        }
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
        skills = skills == null ? List.of() : List.copyOf(skills);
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

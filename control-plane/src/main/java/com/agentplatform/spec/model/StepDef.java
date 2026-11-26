package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Definition of a single step / node in the agent execution flow.
 * Supports:
 *   - Direct API/Tool execution steps (Zero-LLM cost/latency)
 *   - Step-level model and temperature overrides
 *   - Structured output schemas
 *   - Dynamic branching and fast-close early exit routing
 *   - Guarded feedback loops with bounded retries (maxRetries & onExceeded)
 *   - Subagent / Child Workflow delegation (subagent, subagentInput, sharedMemoryMount)
 *   - Failure routing & error escalation (onError)
 *   - Configurable execution history mode (historyMode: latest vs append)
 */
public record StepDef(
    @NotBlank
    String id,
    
    @JsonProperty("modelClass")
    @Nullable
    String modelClass,
    
    @JsonProperty("systemPrompt")
    @Nullable
    String systemPrompt,
    
    List<String> tools,
    
    @JsonProperty("timeoutSeconds")
    int timeoutSeconds,

    @JsonProperty("outputSchema")
    @Nullable
    Map<String, Object> outputSchema,

    @JsonProperty("next")
    @Nullable
    String next,

    @JsonProperty("temperature")
    @Nullable
    Double temperature,

    @JsonProperty("directTool")
    @Nullable
    String directTool,

    @JsonProperty("branchRoutes")
    @Nullable
    Map<String, String> branchRoutes,

    @JsonProperty("toolChoice")
    @Nullable
    String toolChoice,

    @JsonProperty("parallelToolCalls")
    @Nullable
    Boolean parallelToolCalls,

    @JsonProperty("maxRetries")
    @Nullable
    Integer maxRetries,

    @JsonProperty("onExceeded")
    @Nullable
    String onExceeded,

    @JsonProperty("subagent")
    @Nullable
    String subagent,

    @JsonProperty("subagentInput")
    @Nullable
    String subagentInput,

    @JsonProperty("sharedMemoryMount")
    @Nullable
    String sharedMemoryMount,

    @JsonProperty("onError")
    @Nullable
    String onError,

    @JsonProperty("historyMode")
    @Nullable
    String historyMode,

    @JsonProperty("awaitEvent")
    @Nullable
    String awaitEvent,

    @JsonProperty("eventCorrelationKey")
    @Nullable
    String eventCorrelationKey,

    @JsonProperty("skill")
    @Nullable
    String skill
) {
    public StepDef(
        String id,
        @Nullable String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, null, null, null, null, null, null, null, null, null, null, null, null, null, "latest", null, null, null);
    }

    public static StepDef directTool(String id, String directTool, int timeoutSeconds) {
        return new StepDef(id, null, null, List.of(), timeoutSeconds, null, null, null, directTool, null, null, null, null, null, null, null, null, null, "latest", null, null, null);
    }

    public static StepDef directTool(String id, String directTool) {
        return directTool(id, directTool, 30);
    }

    public static StepDef subagent(
        String id,
        String subagent,
        @Nullable String subagentInput,
        @Nullable String sharedMemoryMount,
        @Nullable String next,
        @Nullable String onError
    ) {
        return new StepDef(id, null, null, List.of(), 60, null, next, null, null, null, null, null, null, null, subagent, subagentInput, sharedMemoryMount, onError, "latest", null, null, null);
    }

    public static StepDef subagent(String id, String subagent, @Nullable String subagentInput, @Nullable String next) {
        return subagent(id, subagent, subagentInput, null, next, null);
    }

    public static StepDef awaitEvent(
        String id,
        String eventName,
        @Nullable String correlationKey,
        @Nullable String next,
        @Nullable String onError
    ) {
        return new StepDef(id, null, null, List.of(), 3600, null, next, null, null, null, null, null, null, null, null, null, null, onError, "latest", eventName, correlationKey, null);
    }

    public static StepDef awaitEvent(String id, String eventName, @Nullable String correlationKey) {
        return awaitEvent(id, eventName, correlationKey, null, null);
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public Builder toBuilder() {
        return new Builder(id)
            .modelClass(modelClass)
            .systemPrompt(systemPrompt)
            .tools(tools)
            .timeoutSeconds(timeoutSeconds)
            .outputSchema(outputSchema)
            .next(next)
            .temperature(temperature)
            .directTool(directTool)
            .branchRoutes(branchRoutes)
            .toolChoice(toolChoice)
            .parallelToolCalls(parallelToolCalls)
            .maxRetries(maxRetries)
            .onExceeded(onExceeded)
            .subagent(subagent)
            .subagentInput(subagentInput)
            .sharedMemoryMount(sharedMemoryMount)
            .onError(onError)
            .historyMode(historyMode)
            .awaitEvent(awaitEvent)
            .eventCorrelationKey(eventCorrelationKey)
            .skill(skill);
    }

    public static class Builder {
        private final String id;
        private @Nullable String modelClass;
        private @Nullable String systemPrompt;
        private List<String> tools = List.of();
        private int timeoutSeconds = 60;
        private @Nullable Map<String, Object> outputSchema;
        private @Nullable String next;
        private @Nullable Double temperature;
        private @Nullable String directTool;
        private @Nullable Map<String, String> branchRoutes;
        private @Nullable String toolChoice;
        private @Nullable Boolean parallelToolCalls;
        private @Nullable Integer maxRetries;
        private @Nullable String onExceeded;
        private @Nullable String subagent;
        private @Nullable String subagentInput;
        private @Nullable String sharedMemoryMount;
        private @Nullable String onError;
        private String historyMode = "latest";
        private @Nullable String awaitEvent;
        private @Nullable String eventCorrelationKey;
        private @Nullable String skill;

        public Builder(String id) {
            this.id = id;
        }

        public Builder modelClass(@Nullable String modelClass) { this.modelClass = modelClass; return this; }
        public Builder systemPrompt(@Nullable String systemPrompt) { this.systemPrompt = systemPrompt; return this; }
        public Builder tools(List<String> tools) { this.tools = tools; return this; }
        public Builder timeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; return this; }
        public Builder outputSchema(@Nullable Map<String, Object> outputSchema) { this.outputSchema = outputSchema; return this; }
        public Builder next(@Nullable String next) { this.next = next; return this; }
        public Builder temperature(@Nullable Double temperature) { this.temperature = temperature; return this; }
        public Builder directTool(@Nullable String directTool) { this.directTool = directTool; return this; }
        public Builder branchRoutes(@Nullable Map<String, String> branchRoutes) { this.branchRoutes = branchRoutes; return this; }
        public Builder toolChoice(@Nullable String toolChoice) { this.toolChoice = toolChoice; return this; }
        public Builder parallelToolCalls(@Nullable Boolean parallelToolCalls) { this.parallelToolCalls = parallelToolCalls; return this; }
        public Builder maxRetries(@Nullable Integer maxRetries) { this.maxRetries = maxRetries; return this; }
        public Builder onExceeded(@Nullable String onExceeded) { this.onExceeded = onExceeded; return this; }
        public Builder subagent(@Nullable String subagent) { this.subagent = subagent; return this; }
        public Builder subagentInput(@Nullable String subagentInput) { this.subagentInput = subagentInput; return this; }
        public Builder sharedMemoryMount(@Nullable String sharedMemoryMount) { this.sharedMemoryMount = sharedMemoryMount; return this; }
        public Builder onError(@Nullable String onError) { this.onError = onError; return this; }
        public Builder historyMode(String historyMode) { this.historyMode = historyMode; return this; }
        public Builder awaitEvent(@Nullable String awaitEvent) { this.awaitEvent = awaitEvent; return this; }
        public Builder eventCorrelationKey(@Nullable String eventCorrelationKey) { this.eventCorrelationKey = eventCorrelationKey; return this; }
        public Builder skill(@Nullable String skill) { this.skill = skill; return this; }

        public StepDef build() {
            return new StepDef(
                id, modelClass, systemPrompt, tools, timeoutSeconds,
                outputSchema, next, temperature, directTool, branchRoutes,
                toolChoice, parallelToolCalls, maxRetries, onExceeded,
                subagent, subagentInput, sharedMemoryMount, onError,
                historyMode, awaitEvent, eventCorrelationKey, skill
            );
        }
    }

    public StepDef {
        tools = tools == null ? List.of() : List.copyOf(tools);
        timeoutSeconds = timeoutSeconds <= 0 ? 60 : timeoutSeconds;
        outputSchema = outputSchema == null ? null : Map.copyOf(outputSchema);
        branchRoutes = branchRoutes == null ? null : Map.copyOf(branchRoutes);
        parallelToolCalls = parallelToolCalls == null ? Boolean.TRUE : parallelToolCalls;
        historyMode = (historyMode == null || historyMode.isBlank()) ? "latest" : historyMode.toLowerCase();
    }
}

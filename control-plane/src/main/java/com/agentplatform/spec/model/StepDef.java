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
    String eventCorrelationKey
) {
    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String next
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, outputSchema, next, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String next,
        @Nullable Double temperature
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, outputSchema, next, temperature, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String next,
        @Nullable Double temperature,
        @Nullable String directTool,
        @Nullable Map<String, String> branchRoutes
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, outputSchema, next, temperature, directTool, branchRoutes, null, null, null, null, null, null, null, null, null, null, null);
    }

    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String next,
        @Nullable Double temperature,
        @Nullable String directTool,
        @Nullable Map<String, String> branchRoutes,
        @Nullable String toolChoice,
        @Nullable Boolean parallelToolCalls
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, outputSchema, next, temperature, directTool, branchRoutes, toolChoice, parallelToolCalls, null, null, null, null, null, null, null, null, null);
    }

    public StepDef(
        String id,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        int timeoutSeconds,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String next,
        @Nullable Double temperature,
        @Nullable String directTool,
        @Nullable Map<String, String> branchRoutes,
        @Nullable String toolChoice,
        @Nullable Boolean parallelToolCalls,
        @Nullable Integer maxRetries,
        @Nullable String onExceeded
    ) {
        this(id, modelClass, systemPrompt, tools, timeoutSeconds, outputSchema, next, temperature, directTool, branchRoutes, toolChoice, parallelToolCalls, maxRetries, onExceeded, null, null, null, null, null, null, null);
    }

    public static StepDef subagent(
        String id,
        String subagent,
        @Nullable String subagentInput,
        @Nullable String sharedMemoryMount,
        @Nullable String next,
        @Nullable String onError
    ) {
        return new StepDef(id, null, null, List.of(), 60, null, next, null, null, null, null, null, null, null, subagent, subagentInput, sharedMemoryMount, onError, "latest", null, null);
    }

    public static StepDef awaitEvent(
        String id,
        String eventName,
        @Nullable String correlationKey,
        @Nullable String next,
        @Nullable String onError
    ) {
        return new StepDef(id, null, null, List.of(), 3600, null, next, null, null, null, null, null, null, null, null, null, null, onError, "latest", eventName, correlationKey);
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

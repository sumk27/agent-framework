package com.agentplatform.orchestration.activity;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Temporal Activity interface for dispatching tasks to the Python AI Worker.
 */
@ActivityInterface
public interface PythonWorkerActivity {

    record StepPlan(
        String stepId,
        String modelClass,
        @Nullable String systemPrompt,
        List<String> tools,
        @Nullable Double temperature,
        @Nullable Map<String, Object> outputSchema,
        @Nullable String nextStepId,
        @Nullable String directTool,
        @Nullable Map<String, String> branchRoutes,
        @Nullable Integer maxRetries,
        @Nullable String onExceeded,
        @Nullable String subagent,
        @Nullable String subagentInput,
        @Nullable String sharedMemoryMount,
        @Nullable String onError,
        @Nullable String historyMode,
        @Nullable String awaitEvent,
        @Nullable String eventCorrelationKey,
        @Nullable String skill
    ) {
        public StepPlan(
            String stepId,
            String modelClass,
            @Nullable String systemPrompt,
            List<String> tools,
            @Nullable Double temperature,
            @Nullable Map<String, Object> outputSchema,
            @Nullable String nextStepId
        ) {
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, null, null, null, null, null, null, null, null, "latest", null, null, null);
        }

        public static StepPlan directTool(String stepId, String directTool, @Nullable String nextStepId) {
            return new StepPlan(stepId, "FAST_CHEAP", null, List.of(), null, null, nextStepId, directTool, null, null, null, null, null, null, null, "latest", null, null, null);
        }

        public static StepPlan subagent(String stepId, String subagent, @Nullable String subagentInput, @Nullable String nextStepId) {
            return new StepPlan(stepId, "FAST_CHEAP", null, List.of(), null, null, nextStepId, null, null, null, null, subagent, subagentInput, null, null, "latest", null, null, null);
        }

        public static StepPlan awaitEvent(String stepId, String awaitEvent, String eventCorrelationKey, @Nullable String nextStepId) {
            return new StepPlan(
                stepId, "FAST_CHEAP", null, List.of(), null, null, nextStepId, null, null, null, null, null, null, null, null, "latest", awaitEvent, eventCorrelationKey, null
            );
        }

        public static Builder builder(String stepId) {
            return new Builder(stepId);
        }

        public Builder toBuilder() {
            return new Builder(stepId)
                .modelClass(modelClass)
                .systemPrompt(systemPrompt)
                .tools(tools)
                .temperature(temperature)
                .outputSchema(outputSchema)
                .nextStepId(nextStepId)
                .directTool(directTool)
                .branchRoutes(branchRoutes)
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
            private final String stepId;
            private String modelClass = "FAST_CHEAP";
            private @Nullable String systemPrompt;
            private List<String> tools = List.of();
            private @Nullable Double temperature;
            private @Nullable Map<String, Object> outputSchema;
            private @Nullable String nextStepId;
            private @Nullable String directTool;
            private @Nullable Map<String, String> branchRoutes;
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

            public Builder(String stepId) { this.stepId = stepId; }
            public Builder modelClass(String modelClass) { this.modelClass = modelClass; return this; }
            public Builder systemPrompt(@Nullable String systemPrompt) { this.systemPrompt = systemPrompt; return this; }
            public Builder tools(List<String> tools) { this.tools = tools; return this; }
            public Builder temperature(@Nullable Double temperature) { this.temperature = temperature; return this; }
            public Builder outputSchema(@Nullable Map<String, Object> outputSchema) { this.outputSchema = outputSchema; return this; }
            public Builder nextStepId(@Nullable String nextStepId) { this.nextStepId = nextStepId; return this; }
            public Builder directTool(@Nullable String directTool) { this.directTool = directTool; return this; }
            public Builder branchRoutes(@Nullable Map<String, String> branchRoutes) { this.branchRoutes = branchRoutes; return this; }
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

            public StepPlan build() {
                return new StepPlan(
                    stepId, modelClass, systemPrompt, tools, temperature, outputSchema,
                    nextStepId, directTool, branchRoutes, maxRetries, onExceeded,
                    subagent, subagentInput, sharedMemoryMount, onError,
                    historyMode, awaitEvent, eventCorrelationKey, skill
                );
            }
        }
    }

    record AgentPlan(
        String agentName,
        String version,
        String instructions,
        List<StepPlan> steps,
        Map<String, Boolean> toolApprovalRequirements,
        int maxTurns,
        int maxStepTransitions,
        int maxSubagentDepth,
        List<String> allowedSubagents
    ) {
        public AgentPlan(
            String agentName,
            String version,
            String instructions,
            List<StepPlan> steps,
            Map<String, Boolean> toolApprovalRequirements,
            int maxTurns
        ) {
            this(agentName, version, instructions, steps, toolApprovalRequirements, maxTurns, 30, 3, List.of());
        }
    }

    record SchemaValidationResult(
        boolean valid,
        List<String> errors,
        String correctionPrompt
    ) {}

    record StepExecutionRequest(
        String runId,
        String agentName,
        String stepId,
        String modelClass,
        String fullPrompt,
        String userToken,
        @Nullable String skill,
        @Nullable String version
    ) {
        public StepExecutionRequest(
            String runId,
            String agentName,
            String stepId,
            String modelClass,
            String fullPrompt,
            String userToken
        ) {
            this(runId, agentName, stepId, modelClass, fullPrompt, userToken, null, null);
        }

        public StepExecutionRequest(
            String runId,
            String agentName,
            String stepId,
            String modelClass,
            String fullPrompt,
            String userToken,
            @Nullable String skill
        ) {
            this(runId, agentName, stepId, modelClass, fullPrompt, userToken, skill, null);
        }
    }

    record StepExecutionResult(
        boolean isSuccess,
        String outputContent,
        boolean requiresToolCall,
        String requestedToolName,
        Map<String, Object> toolArguments,
        int tokensUsed
    ) {}

    record ToolExecutionRequest(
        String runId,
        String toolName,
        Map<String, Object> arguments,
        String userId,
        String userToken,
        @Nullable String agentName,
        @Nullable String version
    ) {
        public ToolExecutionRequest(
            String runId,
            String toolName,
            Map<String, Object> arguments,
            String userId,
            String userToken
        ) {
            this(runId, toolName, arguments, userId, userToken, null, null);
        }

        public ToolExecutionRequest(
            String runId,
            String toolName,
            Map<String, Object> arguments,
            String userId,
            String userToken,
            @Nullable String agentName
        ) {
            this(runId, toolName, arguments, userId, userToken, agentName, null);
        }
    }

    record ToolExecutionResult(
        boolean success,
        Object output,
        String error,
        long durationMs
    ) {}

    record StepCheckpointRequest(
        String runId,
        int stepNumber,
        String nodeName,
        String stateSnapshotJson
    ) {}

    @ActivityMethod
    StepExecutionResult executeModelStep(StepExecutionRequest request);

    @ActivityMethod
    ToolExecutionResult executeTool(ToolExecutionRequest request);

    @ActivityMethod
    default void recordCheckpoint(StepCheckpointRequest request) {
    }

    @ActivityMethod
    default AgentPlan loadAgentPlan(String agentName, String environment) {
        return new AgentPlan(
            agentName,
            "1.0.0",
            "",
            List.of(new StepPlan("step_1", "FAST_CHEAP", null, List.of(), null, null, null)),
            Map.of(),
            10
        );
    }

    @ActivityMethod
    default SchemaValidationResult validateStepOutput(Map<String, Object> outputSchema, String content) {
        return new SchemaValidationResult(true, List.of(), "");
    }
}

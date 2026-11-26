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
        @Nullable String eventCorrelationKey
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
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, null, null, null, null, null, null, null, null, "latest", null, null);
        }

        public StepPlan(
            String stepId,
            String modelClass,
            @Nullable String systemPrompt,
            List<String> tools,
            @Nullable Double temperature,
            @Nullable Map<String, Object> outputSchema,
            @Nullable String nextStepId,
            @Nullable String directTool,
            @Nullable Map<String, String> branchRoutes
        ) {
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, directTool, branchRoutes, null, null, null, null, null, null, "latest", null, null);
        }

        public StepPlan(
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
            @Nullable String onExceeded
        ) {
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, directTool, branchRoutes, maxRetries, onExceeded, null, null, null, null, "latest", null, null);
        }

        public StepPlan(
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
            @Nullable String historyMode
        ) {
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, directTool, branchRoutes, maxRetries, onExceeded, subagent, subagentInput, sharedMemoryMount, onError, historyMode, null, null);
        }

        public static StepPlan awaitEvent(String stepId, String awaitEvent, String eventCorrelationKey, @Nullable String nextStepId) {
            return new StepPlan(
                stepId, "small", null, List.of(), null, null, nextStepId, null, null, null, null, null, null, null, null, "latest", awaitEvent, eventCorrelationKey
            );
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
        String userToken
    ) {}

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
        String userToken
    ) {}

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

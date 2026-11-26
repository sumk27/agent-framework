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
        @Nullable String onExceeded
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
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, null, null, null, null);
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
            this(stepId, modelClass, systemPrompt, tools, temperature, outputSchema, nextStepId, directTool, branchRoutes, null, null);
        }
    }

    record AgentPlan(
        String agentName,
        String version,
        String instructions,
        List<StepPlan> steps,
        Map<String, Boolean> toolApprovalRequirements,
        int maxTurns
    ) {}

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

    @ActivityMethod
    StepExecutionResult executeModelStep(StepExecutionRequest request);

    @ActivityMethod
    ToolExecutionResult executeTool(ToolExecutionRequest request);
}

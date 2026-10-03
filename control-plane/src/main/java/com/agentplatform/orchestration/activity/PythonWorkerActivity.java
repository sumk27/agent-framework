package com.agentplatform.orchestration.activity;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.Map;

/**
 * Temporal Activity interface for dispatching tasks to the Python AI Worker.
 */
@ActivityInterface
public interface PythonWorkerActivity {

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
    StepExecutionResult executeModelStep(StepExecutionRequest request);

    @ActivityMethod
    ToolExecutionResult executeTool(ToolExecutionRequest request);
}

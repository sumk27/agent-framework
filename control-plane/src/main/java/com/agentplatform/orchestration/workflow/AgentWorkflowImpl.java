package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Implementation of durable agent workflow.
 * Manages multi-turn reasoning loops, tool dispatch activities, and pauses for Human-in-the-Loop approvals.
 */
public class AgentWorkflowImpl implements AgentWorkflow {

    private String currentStatus = "INITIALIZING";
    private Boolean isApproved = null;
    private int totalTokensAccumulated = 0;

    private final PythonWorkerActivity activity = Workflow.newActivityStub(
        PythonWorkerActivity.class,
        ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(5))
            .setRetryOptions(
                RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setMaximumInterval(Duration.ofSeconds(30))
                    .setBackoffCoefficient(2.0)
                    .setMaximumAttempts(4)
                    .build()
            )
            .build()
    );

    @Override
    public WorkflowExecutionResult runAgent(
        String runId,
        String agentName,
        String initialPrompt,
        String environment,
        String userId,
        String userToken
    ) {
        currentStatus = "RUNNING";

        // Step 1: Execute primary model reasoning step
        PythonWorkerActivity.StepExecutionRequest stepRequest = new PythonWorkerActivity.StepExecutionRequest(
            runId, agentName, "triage_step", "FAST_CHEAP", initialPrompt, userToken
        );

        PythonWorkerActivity.StepExecutionResult stepResult = activity.executeModelStep(stepRequest);
        totalTokensAccumulated += stepResult.tokensUsed();

        if (!stepResult.isSuccess()) {
            currentStatus = "FAILED";
            return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, "Model step execution failed");
        }

        // Step 2: Handle Tool Invocation (if requested by LLM)
        if (stepResult.requiresToolCall()) {
            String toolName = stepResult.requestedToolName();
            boolean isDestructive = toolName.toLowerCase().contains("refund") || toolName.toLowerCase().contains("delete");

            // Human-in-the-Loop Approval Gate:
            if (isDestructive) {
                currentStatus = "WAITING_APPROVAL";
                // Await external Human Signal (up to 24 hours)
                boolean signalReceived = Workflow.await(Duration.ofHours(24), () -> isApproved != null);

                if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                    currentStatus = "REJECTED";
                    return new WorkflowExecutionResult(
                        runId, "REJECTED", "Tool execution was rejected by human operator", totalTokensAccumulated, null
                    );
                }
            }

            // Execute tool in Python Worker Activity
            currentStatus = "EXECUTING_TOOL";
            PythonWorkerActivity.ToolExecutionRequest toolRequest = new PythonWorkerActivity.ToolExecutionRequest(
                runId, toolName, stepResult.toolArguments(), userId, userToken
            );

            PythonWorkerActivity.ToolExecutionResult toolResult = activity.executeTool(toolRequest);
            if (!toolResult.success()) {
                currentStatus = "TOOL_FAILED";
                return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, toolResult.error());
            }

            currentStatus = "COMPLETED";
            return new WorkflowExecutionResult(
                runId, "COMPLETED", "Tool executed successfully: " + toolResult.output(), totalTokensAccumulated, null
            );
        }

        currentStatus = "COMPLETED";
        return new WorkflowExecutionResult(
            runId, "COMPLETED", stepResult.outputContent(), totalTokensAccumulated, null
        );
    }

    @Override
    public void submitHumanApproval(String approvalId, boolean approved) {
        this.isApproved = approved;
    }

    @Override
    public String getCurrentStatus() {
        return currentStatus;
    }
}

package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.spec.model.HooksConfig;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Map;

/**
 * Implementation of durable agent workflow.
 * Manages multi-turn reasoning loops, tool dispatch activities, lifecycle hooks, and pauses for Human-in-the-Loop approvals.
 */
public class AgentWorkflowImpl implements AgentWorkflow {

    private String currentStatus = "INITIALIZING";
    private Boolean isApproved = null;
    private int totalTokensAccumulated = 0;
    private final HookExecutionEngine hookEngine;
    private final HooksConfig hooksConfig;

    public AgentWorkflowImpl() {
        this(new HookExecutionEngine(), HooksConfig.empty());
    }

    public AgentWorkflowImpl(HookExecutionEngine hookEngine, HooksConfig hooksConfig) {
        this.hookEngine = hookEngine != null ? hookEngine : new HookExecutionEngine();
        this.hooksConfig = hooksConfig != null ? hooksConfig : HooksConfig.empty();
    }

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

        // Pre-Invocation Hook Interception
        PreInvocationOutcome preInvOutcome = hookEngine.evaluatePreInvocation(hooksConfig, initialPrompt, null);
        String effectivePrompt = preInvOutcome.effectivePrompt();

        // Step 1: Execute primary model reasoning step
        PythonWorkerActivity.StepExecutionRequest stepRequest = new PythonWorkerActivity.StepExecutionRequest(
            runId, agentName, "triage_step", "FAST_CHEAP", effectivePrompt, userToken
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
            Map<String, Object> toolArguments = stepResult.toolArguments();

            // Pre-Tool Hook Interception
            PreToolOutcome preToolOutcome = hookEngine.evaluatePreTool(hooksConfig, toolName, toolArguments);

            // 1. If DENIED by policy -> Abort immediately
            if (preToolOutcome instanceof PreToolOutcome.Denied denied) {
                currentStatus = "TOOL_DENIED";
                return new WorkflowExecutionResult(
                    runId, "FAILED", null, totalTokensAccumulated, "Pre-tool hook denied execution: " + denied.reason()
                );
            }

            // 2. If REQUIRES_APPROVAL -> Suspend and await human signal
            boolean requiresApproval = (preToolOutcome instanceof PreToolOutcome.RequiresApproval)
                || toolName.toLowerCase().contains("refund")
                || toolName.toLowerCase().contains("delete");

            if (requiresApproval) {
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

            // 3. If REWRITTEN -> Overwrite tool arguments
            if (preToolOutcome instanceof PreToolOutcome.Rewritten rewritten) {
                toolArguments = rewritten.modifiedArguments();
            }

            // Execute tool in Python Worker Activity
            currentStatus = "EXECUTING_TOOL";
            PythonWorkerActivity.ToolExecutionRequest toolRequest = new PythonWorkerActivity.ToolExecutionRequest(
                runId, toolName, toolArguments, userId, userToken
            );

            PythonWorkerActivity.ToolExecutionResult toolResult = activity.executeTool(toolRequest);
            if (!toolResult.success()) {
                currentStatus = "TOOL_FAILED";
                return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, toolResult.error());
            }

            // Post-Tool Hook Interception (Secret Scrubbing & Auditing)
            String rawOutput = toolResult.output() != null ? toolResult.output().toString() : "";
            PostToolOutcome postToolOutcome = hookEngine.evaluatePostTool(hooksConfig, toolName, rawOutput);
            String safeOutput = postToolOutcome.sanitizedOutput();

            // Evaluate Stop Hooks
            StopOutcome stopOutcome = hookEngine.evaluateStop(hooksConfig, "COMPLETED", true);
            if (stopOutcome instanceof StopOutcome.Blocked blocked) {
                currentStatus = "STOP_BLOCKED";
                return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, blocked.reason());
            }

            currentStatus = "COMPLETED";
            return new WorkflowExecutionResult(
                runId, "COMPLETED", "Tool executed successfully: " + safeOutput, totalTokensAccumulated, null
            );
        }

        // Post-Invocation Hook Validation
        var postInvOutcome = hookEngine.evaluatePostInvocation(hooksConfig, stepResult.outputContent());
        if (!postInvOutcome.valid()) {
            currentStatus = "FAILED";
            return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, String.join("; ", postInvOutcome.validationMessages()));
        }

        // Evaluate Stop Hooks
        StopOutcome stopOutcome = hookEngine.evaluateStop(hooksConfig, "COMPLETED", true);
        if (stopOutcome instanceof StopOutcome.Blocked blocked) {
            currentStatus = "STOP_BLOCKED";
            return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, blocked.reason());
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

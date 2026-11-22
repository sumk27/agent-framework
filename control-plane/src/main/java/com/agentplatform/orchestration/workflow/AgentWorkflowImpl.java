package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.compaction.ToolOutputVirtualizer;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation of durable agent workflow.
 * Manages multi-turn reasoning loops, tool dispatch activities, lifecycle hooks, and pauses for Human-in-the-Loop approvals.
 */
public class AgentWorkflowImpl implements AgentWorkflow {

    private String currentStatus = "INITIALIZING";
    private Boolean isApproved = null;
    private int totalTokensAccumulated = 0;
    private final PythonWorkerActivity activity;
    private final HookExecutionEngine hookEngine;
    private final HooksConfig hooksConfig;
    private final ToolOutputVirtualizer outputVirtualizer;

    public AgentWorkflowImpl() {
        this(new HookExecutionEngine(), HooksConfig.empty());
    }

    public AgentWorkflowImpl(HookExecutionEngine hookEngine, HooksConfig hooksConfig) {
        this(hookEngine, hooksConfig, null);
    }

    public AgentWorkflowImpl(HookExecutionEngine hookEngine, HooksConfig hooksConfig, PythonWorkerActivity customActivity) {
        this.hookEngine = hookEngine != null ? hookEngine : new HookExecutionEngine();
        this.hooksConfig = hooksConfig != null ? hooksConfig : HooksConfig.empty();
        this.outputVirtualizer = new ToolOutputVirtualizer();
        if (customActivity != null) {
            this.activity = customActivity;
        } else {
            this.activity = Workflow.newActivityStub(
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
        }
    }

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

        // 1. Load Agent Plan (DAG steps, tool approval requirements, maxTurns) from Activity
        PythonWorkerActivity.AgentPlan plan = activity.loadAgentPlan(agentName, environment);
        int maxTurns = plan.maxTurns() > 0 ? plan.maxTurns() : 10;

        List<PythonWorkerActivity.StepPlan> steps = plan.steps();
        if (steps.isEmpty()) {
            steps = List.of(new PythonWorkerActivity.StepPlan("step_1", "FAST_CHEAP", null, List.of(), null, null, null));
        }

        Map<String, PythonWorkerActivity.StepPlan> stepMap = new HashMap<>();
        for (PythonWorkerActivity.StepPlan s : steps) {
            stepMap.put(s.stepId(), s);
        }

        String currentPrompt = effectivePrompt;
        String finalOutput = "";

        // 2. Execute DAG Steps with Step-Level Models, Tool Whitelisting & Feedback Loops
        PythonWorkerActivity.StepPlan currentStep = steps.getFirst();
        int stepExecutionIndex = 0;
        int maxStepLimit = 20; // safety ceiling against infinite cyclic transitions

        while (currentStep != null && stepExecutionIndex < maxStepLimit) {
            stepExecutionIndex++;
            currentStatus = "EXECUTING_STEP_" + currentStep.stepId();

            String stepOutput = "";

            if (currentStep.directTool() != null && !currentStep.directTool().isBlank()) {
                // Direct Tool/API Step (Zero-LLM token cost & latency)
                String toolName = currentStep.directTool();
                currentStatus = "EXECUTING_DIRECT_TOOL_" + toolName;

                Map<String, Object> toolArgs = Map.of("input", currentPrompt);
                PreToolOutcome preToolOutcome = hookEngine.evaluatePreTool(hooksConfig, toolName, toolArgs);
                switch (preToolOutcome) {
                    case PreToolOutcome.Denied(var reason) -> {
                        currentStatus = "TOOL_DENIED";
                        return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, "Direct tool denied: " + reason);
                    }
                    case PreToolOutcome.RequiresApproval(var reason) -> {
                        currentStatus = "WAITING_APPROVAL";
                        boolean signalReceived = awaitApproval(Duration.ofHours(24));
                        if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                            currentStatus = "REJECTED";
                            return new WorkflowExecutionResult(runId, "REJECTED", "Tool execution was rejected: " + reason, totalTokensAccumulated, null);
                        }
                        this.isApproved = null;
                        currentStatus = "RUNNING";
                    }
                    case PreToolOutcome.Rewritten(var modifiedArgs) -> toolArgs = modifiedArgs;
                    case PreToolOutcome.Allowed() -> {}
                }

                PythonWorkerActivity.ToolExecutionRequest toolRequest = new PythonWorkerActivity.ToolExecutionRequest(
                    runId, toolName, toolArgs, userId, userToken
                );
                PythonWorkerActivity.ToolExecutionResult toolResult = activity.executeTool(toolRequest);
                if (!toolResult.success()) {
                    currentStatus = "TOOL_FAILED";
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, toolResult.error());
                }

                PostToolOutcome postToolOutcome = hookEngine.evaluatePostTool(hooksConfig, toolName, toolResult.output() != null ? toolResult.output().toString() : "");
                ToolOutputVirtualizer.VirtualizedOutput virtualized = outputVirtualizer.virtualize(toolName, runId, postToolOutcome.sanitizedOutput());
                stepOutput = virtualized.displayedOutput();
                finalOutput = stepOutput;
            } else {
                if (currentStep.systemPrompt() != null && !currentPrompt.contains(currentStep.systemPrompt())) {
                    currentPrompt = currentStep.systemPrompt() + "\n\n" + currentPrompt;
                }

                int currentTurn = 0;
                int schemaRetries = 0;

                while (currentTurn < maxTurns) {
                    currentTurn++;
                    PythonWorkerActivity.StepExecutionRequest stepRequest = new PythonWorkerActivity.StepExecutionRequest(
                        runId, agentName, currentStep.stepId(), currentStep.modelClass(), currentPrompt, userToken
                    );

                    PythonWorkerActivity.StepExecutionResult stepResult = activity.executeModelStep(stepRequest);
                    totalTokensAccumulated += stepResult.tokensUsed();

                    if (!stepResult.isSuccess()) {
                        currentStatus = "FAILED";
                        return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, "Model step execution failed: " + currentStep.stepId());
                    }

                    stepOutput = stepResult.outputContent();

                    // Check if model requested a tool invocation
                    if (stepResult.requiresToolCall()) {
                        String toolName = stepResult.requestedToolName();
                        Map<String, Object> toolArguments = stepResult.toolArguments();

                        // Pre-Tool Hook Interception
                        PreToolOutcome preToolOutcome = hookEngine.evaluatePreTool(hooksConfig, toolName, toolArguments);

                        boolean policyRequiresApproval = false;
                        switch (preToolOutcome) {
                            case PreToolOutcome.Denied(var reason) -> {
                                currentStatus = "TOOL_DENIED";
                                return new WorkflowExecutionResult(
                                    runId, "FAILED", null, totalTokensAccumulated, "Pre-tool hook denied execution: " + reason
                                );
                            }
                            case PreToolOutcome.RequiresApproval(_) -> policyRequiresApproval = true;
                            case PreToolOutcome.Rewritten(var modifiedArgs) -> toolArguments = modifiedArgs;
                            case PreToolOutcome.Allowed() -> {}
                        }

                        // Suspend and await human signal if policy or tool requires approval
                        boolean requiresApproval = policyRequiresApproval
                            || Boolean.TRUE.equals(plan.toolApprovalRequirements().get(toolName))
                            || toolName.toLowerCase().contains("refund")
                            || toolName.toLowerCase().contains("delete")
                            || toolName.toLowerCase().contains("destroy")
                            || toolName.toLowerCase().contains("approve");

                        if (requiresApproval) {
                            currentStatus = "WAITING_APPROVAL";
                            // Await external Human Signal (up to 24 hours)
                            boolean signalReceived = awaitApproval(Duration.ofHours(24));

                            if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                                currentStatus = "REJECTED";
                                return new WorkflowExecutionResult(
                                    runId, "REJECTED", "Tool execution was rejected by human operator", totalTokensAccumulated, null
                                );
                            }
                            // Reset approval state for subsequent tool turns in the reasoning loop
                            this.isApproved = null;
                            currentStatus = "RUNNING";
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

                        // Virtualize oversized tool output to avoid blowing LLM context window
                        ToolOutputVirtualizer.VirtualizedOutput virtualized = outputVirtualizer.virtualize(toolName, runId, safeOutput);

                        // Feed tool observation into next turn's prompt context
                        currentPrompt = currentPrompt + "\n[Tool " + toolName + " Output]: " + virtualized.displayedOutput();
                        stepOutput = virtualized.displayedOutput();
                    } else {
                        // No tool call requested. Check if step defines an outputSchema
                        if (currentStep.outputSchema() != null && !currentStep.outputSchema().isEmpty() && schemaRetries < 2) {
                            PythonWorkerActivity.SchemaValidationResult schemaRes = activity.validateStepOutput(
                                currentStep.outputSchema(), stepOutput
                            );
                            if (!schemaRes.valid()) {
                                schemaRetries++;
                                currentPrompt = currentPrompt + "\n" + schemaRes.correctionPrompt();
                                continue; // Self-correction retry turn in loop!
                            }
                        }
                        finalOutput = stepOutput;
                        break;
                    }
                }
            }

            // Determine next step with dynamic Branching & Fast-Close support
            String targetStepId = null;
            if (currentStep.branchRoutes() != null && !currentStep.branchRoutes().isEmpty()) {
                for (Map.Entry<String, String> entry : currentStep.branchRoutes().entrySet()) {
                    if (stepOutput.contains(entry.getKey())) {
                        targetStepId = entry.getValue();
                        break;
                    }
                }
            }

            if (targetStepId == null) {
                targetStepId = currentStep.nextStepId();
            }

            if (targetStepId != null && ("END".equalsIgnoreCase(targetStepId) || "COMPLETE".equalsIgnoreCase(targetStepId) || "STOP".equalsIgnoreCase(targetStepId))) {
                currentStep = null; // Fast Close! Immediately terminate workflow without executing remaining steps
            } else if (targetStepId != null && stepMap.containsKey(targetStepId)) {
                currentStep = stepMap.get(targetStepId);
                currentPrompt = currentPrompt + "\n[Step Transition]: Entering " + currentStep.stepId() + " with context: " + stepOutput;
            } else if (targetStepId != null) {
                currentStep = null;
            } else {
                int currIdx = steps.indexOf(currentStep);
                if (currIdx >= 0 && currIdx + 1 < steps.size()) {
                    currentStep = steps.get(currIdx + 1);
                    currentPrompt = currentPrompt + "\n[Step Transition]: Entering " + currentStep.stepId() + " with context: " + stepOutput;
                } else {
                    currentStep = null; // Reached end of DAG
                }
            }
        }

        // Post-Invocation Hook Validation
        var postInvOutcome = hookEngine.evaluatePostInvocation(hooksConfig, finalOutput);
        if (!postInvOutcome.valid()) {
            currentStatus = "FAILED";
            return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, String.join("; ", postInvOutcome.validationMessages()));
        }

        // Evaluate Stop Hooks
        StopOutcome stopOutcome = hookEngine.evaluateStop(hooksConfig, "COMPLETED", true);
        switch (stopOutcome) {
            case StopOutcome.Blocked(var reason) -> {
                currentStatus = "STOP_BLOCKED";
                return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, reason);
            }
            case StopOutcome.Allowed() -> {}
        }

        currentStatus = "COMPLETED";
        return new WorkflowExecutionResult(
            runId, "COMPLETED", finalOutput, totalTokensAccumulated, null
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

    private boolean awaitApproval(Duration timeout) {
        try {
            return Workflow.await(timeout, () -> isApproved != null);
        } catch (Throwable e) {
            // Direct POJO unit test execution or simulation outside Temporal workflow thread
            long deadline = System.currentTimeMillis() + Math.min(timeout.toMillis(), 1000);
            while (System.currentTimeMillis() < deadline && isApproved == null) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return isApproved != null;
        }
    }
}

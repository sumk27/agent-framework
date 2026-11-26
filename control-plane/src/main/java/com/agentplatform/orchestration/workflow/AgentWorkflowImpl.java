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
import org.jspecify.annotations.Nullable;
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
    private @Nullable HumanApprovalDecision pendingApprovalDecision = null;
    private @Nullable PendingApprovalInfo pendingApproval = null;
    private int totalTokensAccumulated = 0;
    private @Nullable StateTree stateTree = null;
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
        this.stateTree = new StateTree(runId, agentName, userId, userToken, null);

        // 2. Execute DAG Steps with Step-Level Models, Tool Whitelisting & Feedback Loops
        PythonWorkerActivity.StepPlan currentStep = steps.getFirst();
        int stepExecutionIndex = 0;
        int maxStepLimit = 20; // safety ceiling against infinite cyclic transitions
        Map<String, Integer> stepRetryCounts = new HashMap<>();

        while (currentStep != null && stepExecutionIndex < maxStepLimit) {
            stepExecutionIndex++;
            currentStatus = "EXECUTING_STEP_" + currentStep.stepId();

            String stepOutput = "";

            if (currentStep.directTool() != null && !currentStep.directTool().isBlank()) {
                // Direct Tool/API Step (Zero-LLM token cost & latency)
                String toolName = currentStep.directTool();
                currentStatus = "EXECUTING_DIRECT_TOOL_" + toolName;

                String resolvedPrompt = this.stateTree != null ? this.stateTree.resolveText(currentPrompt) : currentPrompt;
                Map<String, Object> toolArgs = Map.of("input", resolvedPrompt);
                if (this.stateTree != null) {
                    toolArgs = this.stateTree.resolveMap(toolArgs);
                }
                PreToolOutcome preToolOutcome = hookEngine.evaluatePreTool(hooksConfig, toolName, toolArgs);
                switch (preToolOutcome) {
                    case PreToolOutcome.Denied(var reason) -> {
                        currentStatus = "TOOL_DENIED";
                        return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, "Direct tool denied: " + reason);
                    }
                    case PreToolOutcome.RequiresApproval(var reason) -> {
                        currentStatus = "WAITING_APPROVAL";
                        this.pendingApproval = new PendingApprovalInfo(runId, toolName, toolArgs, null, System.currentTimeMillis());
                        boolean signalReceived = awaitApproval(Duration.ofHours(24));
                        if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                            this.pendingApproval = null;
                            currentStatus = "REJECTED";
                            return new WorkflowExecutionResult(runId, "REJECTED", "Tool execution was rejected: " + reason, totalTokensAccumulated, null);
                        }
                        if (pendingApprovalDecision != null && pendingApprovalDecision.modifiedArguments() != null && !pendingApprovalDecision.modifiedArguments().isEmpty()) {
                            toolArgs = new HashMap<>(toolArgs);
                            toolArgs.putAll(pendingApprovalDecision.modifiedArguments());
                        }
                        this.isApproved = null;
                        this.pendingApprovalDecision = null;
                        this.pendingApproval = null;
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
                if (this.stateTree != null) {
                    this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput);
                }
                finalOutput = stepOutput;
            } else {
                if (currentStep.systemPrompt() != null) {
                    String sysPrompt = this.stateTree != null ? this.stateTree.resolveText(currentStep.systemPrompt()) : currentStep.systemPrompt();
                    if (!currentPrompt.contains(sysPrompt)) {
                        currentPrompt = sysPrompt + "\n\n" + currentPrompt;
                    }
                }
                if (this.stateTree != null) {
                    currentPrompt = this.stateTree.resolveText(currentPrompt);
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
                        if (this.stateTree != null) {
                            toolArguments = this.stateTree.resolveMap(toolArguments);
                        }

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
                            this.pendingApproval = new PendingApprovalInfo(runId, toolName, toolArguments, null, System.currentTimeMillis());
                            // Await external Human Signal (up to 24 hours)
                            boolean signalReceived = awaitApproval(Duration.ofHours(24));

                            if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                                this.pendingApproval = null;
                                currentStatus = "REJECTED";
                                return new WorkflowExecutionResult(
                                    runId, "REJECTED", "Tool execution was rejected by human operator", totalTokensAccumulated, null
                                );
                            }

                            // Retool-style: Apply human parameter modifications if provided!
                            if (pendingApprovalDecision != null && pendingApprovalDecision.modifiedArguments() != null && !pendingApprovalDecision.modifiedArguments().isEmpty()) {
                                toolArguments = new HashMap<>(toolArguments);
                                toolArguments.putAll(pendingApprovalDecision.modifiedArguments());
                            }

                            // Reset approval state for subsequent tool turns in the reasoning loop
                            this.isApproved = null;
                            this.pendingApprovalDecision = null;
                            this.pendingApproval = null;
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
                        if (this.stateTree != null) {
                            this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput);
                        }
                        break;
                    }
                }
            }

            // Determine next step with dynamic Branching, Loop Guards & Fast-Close support
            String targetStepId = null;
            boolean matchedBranch = false;
            if (currentStep.branchRoutes() != null && !currentStep.branchRoutes().isEmpty()) {
                for (Map.Entry<String, String> entry : currentStep.branchRoutes().entrySet()) {
                    if (stepOutput.contains(entry.getKey())) {
                        targetStepId = entry.getValue();
                        matchedBranch = true;
                        break;
                    }
                }
            }

            if (targetStepId == null) {
                targetStepId = currentStep.nextStepId();
            }

            // Loop Guard: If currentStep has maxRetries specified and a branch route triggered
            if (currentStep.maxRetries() != null && currentStep.maxRetries() >= 0 && matchedBranch) {
                int retryCount = stepRetryCounts.getOrDefault(currentStep.stepId(), 0);
                if (retryCount >= currentStep.maxRetries()) {
                    if (currentStep.onExceeded() != null && !currentStep.onExceeded().isBlank()) {
                        targetStepId = currentStep.onExceeded();
                    } else {
                        currentStatus = "LOOP_LIMIT_EXCEEDED";
                        return new WorkflowExecutionResult(
                            runId, "FAILED", null, totalTokensAccumulated,
                            "Step '" + currentStep.stepId() + "' exceeded maxRetries (" + currentStep.maxRetries() + ") without onExceeded route"
                        );
                    }
                } else {
                    stepRetryCounts.put(currentStep.stepId(), retryCount + 1);
                }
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
        submitApprovalDecision(new HumanApprovalDecision(approvalId, approved, null, null));
    }

    @Override
    public void submitApprovalDecision(HumanApprovalDecision decision) {
        this.pendingApprovalDecision = decision;
        this.isApproved = decision.approved();
    }

    @Override
    public @Nullable PendingApprovalInfo getPendingApproval() {
        return pendingApproval;
    }

    @Override
    public String getCurrentStatus() {
        return currentStatus;
    }

    @Override
    public Map<String, Object> getStateTreeSnapshot() {
        return stateTree != null ? stateTree.getSnapshot() : Map.of();
    }

    private boolean awaitApproval(Duration timeout) {
        try {
            return Workflow.await(timeout, () -> isApproved != null);
        } catch (Throwable e) {
            // Direct POJO unit test execution or simulation outside Temporal workflow thread
            long deadline = System.currentTimeMillis() + Math.min(timeout.toMillis(), 10000);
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

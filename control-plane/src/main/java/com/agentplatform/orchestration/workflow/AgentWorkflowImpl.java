package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.compaction.ToolOutputVirtualizer;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.spec.model.HooksConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Workflow;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation of durable agent workflow.
 * Manages multi-turn reasoning loops, tool dispatch activities, lifecycle hooks,
 * subagent child workflow execution, and pauses for Human-in-the-Loop approvals.
 */
public class AgentWorkflowImpl implements AgentWorkflow {

    private String currentStatus = "INITIALIZING";
    private Boolean isApproved = null;
    private @Nullable HumanApprovalDecision pendingApprovalDecision = null;
    private @Nullable PendingApprovalInfo pendingApproval = null;
    private int totalTokensAccumulated = 0;
    private @Nullable StateTree stateTree = null;
    private final Map<String, String> receivedEvents = new HashMap<>();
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

    public WorkflowExecutionResult runAgent(
        String runId,
        String agentName,
        String initialPrompt,
        String environment,
        String userId,
        String userToken
    ) {
        return runAgent(runId, agentName, initialPrompt, environment, userId, ExecutionContext.rootWithToken(userToken));
    }

    @Override
    public WorkflowExecutionResult runAgent(
        String runId,
        String agentName,
        String initialPrompt,
        String environment,
        String userId,
        @Nullable ExecutionContext executionContext
    ) {
        currentStatus = "RUNNING";
        ExecutionContext currentContext = executionContext != null ? executionContext : ExecutionContext.root();
        String userToken = currentContext.userToken() != null ? currentContext.userToken() : "";

        // Pre-Invocation Hook Interception
        PreInvocationOutcome preInvOutcome = hookEngine.evaluatePreInvocation(hooksConfig, initialPrompt, null);
        String effectivePrompt = preInvOutcome.effectivePrompt();

        // 1. Load Agent Plan (DAG steps, tool approval requirements, maxTurns, subagents, transitions) from Activity
        PythonWorkerActivity.AgentPlan plan = activity.loadAgentPlan(agentName, environment);
        int maxTurns = plan.maxTurns() > 0 ? plan.maxTurns() : 10;
        int maxStepLimit = plan.maxStepTransitions() > 0 ? plan.maxStepTransitions() : 30;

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
        if (currentContext.initialSeedState() != null) {
            this.stateTree = StateTree.fromSnapshot(currentContext.initialSeedState(), runId, null);
        } else {
            this.stateTree = new StateTree(runId, agentName, userId, userToken, null);
        }
        if (currentContext.sharedMemoryMount() != null) {
            this.stateTree.setContextVariable("sharedMemoryMount", currentContext.sharedMemoryMount());
        }

        // 2. Execute DAG Steps with Step-Level Models, Tool Whitelisting, Subagents & Feedback Loops
        PythonWorkerActivity.StepPlan currentStep;
        if (currentContext.startStepId() != null && stepMap.containsKey(currentContext.startStepId())) {
            currentStep = stepMap.get(currentContext.startStepId());
            if (currentContext.forkedFromRunId() != null) {
                currentPrompt = currentPrompt + "\n[Time-Travel Fork Resumed at step '" + currentStep.stepId() + "' from run '" + currentContext.forkedFromRunId() + "']";
            }
        } else {
            currentStep = steps.getFirst();
        }
        int stepExecutionIndex = 0;
        Map<String, Integer> stepRetryCounts = new HashMap<>();

        while (currentStep != null && stepExecutionIndex < maxStepLimit) {
            stepExecutionIndex++;
            currentStatus = "EXECUTING_STEP_" + currentStep.stepId();

            String stepOutput = "";

            if (currentStep.subagent() != null && !currentStep.subagent().isBlank()) {
                // Subagent / Child Workflow Step
                String subagentName = currentStep.subagent();
                currentStatus = "EXECUTING_SUBAGENT_" + subagentName;

                // 1. Recursion Depth check
                int currentDepth = currentContext.callDepth();
                int maxDepth = plan.maxSubagentDepth() > 0 ? plan.maxSubagentDepth() : 3;
                if (currentDepth >= maxDepth) {
                    String depthErr = "Subagent depth limit exceeded: currentDepth=" + currentDepth + " >= maxDepth=" + maxDepth;
                    currentStatus = "SUBAGENT_DEPTH_EXCEEDED";
                    if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                        this.stateTree.recordStepFailure(currentStep.stepId(), depthErr);
                        checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + depthErr;
                        currentStep = stepMap.get(currentStep.onError());
                        continue;
                    }
                    this.stateTree.recordStepFailure(currentStep.stepId(), depthErr);
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, depthErr);
                }

                // 2. Cycle Detection check
                List<String> callStack = currentContext.callStack();
                if (callStack.contains(subagentName) || agentName.equalsIgnoreCase(subagentName)) {
                    String cycleErr = "Subagent cycle detected: target '" + subagentName + "' is already in active call stack: " + callStack;
                    currentStatus = "SUBAGENT_CYCLE_DETECTED";
                    if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                        this.stateTree.recordStepFailure(currentStep.stepId(), cycleErr);
                        checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + cycleErr;
                        currentStep = stepMap.get(currentStep.onError());
                        continue;
                    }
                    this.stateTree.recordStepFailure(currentStep.stepId(), cycleErr);
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, cycleErr);
                }

                // 3. Allowed Subagents Whitelist check
                List<String> allowed = plan.allowedSubagents();
                if (allowed != null && !allowed.isEmpty() && !allowed.contains(subagentName)) {
                    String rbacErr = "Subagent invocation denied: target '" + subagentName + "' is not permitted in allowedSubagents whitelist: " + allowed;
                    currentStatus = "SUBAGENT_ACCESS_DENIED";
                    if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                        this.stateTree.recordStepFailure(currentStep.stepId(), rbacErr);
                        checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + rbacErr;
                        currentStep = stepMap.get(currentStep.onError());
                        continue;
                    }
                    this.stateTree.recordStepFailure(currentStep.stepId(), rbacErr);
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, rbacErr);
                }

                // 4. Resolve subagent input and shared memory mount
                String rawSubInput = currentStep.subagentInput() != null ? currentStep.subagentInput() : currentPrompt;
                String resolvedSubInput = this.stateTree.resolveText(rawSubInput);
                String resolvedMount = null;
                if (currentStep.sharedMemoryMount() != null) {
                    resolvedMount = this.stateTree.resolveText(currentStep.sharedMemoryMount());
                }

                String childRunId = runId + "_sub_" + subagentName + "_" + currentStep.stepId();
                ExecutionContext childContext = currentContext.child(agentName, resolvedMount);

                WorkflowExecutionResult childResult = dispatchChildWorkflow(
                    childRunId, subagentName, resolvedSubInput, environment, userId, childContext
                );
                totalTokensAccumulated += childResult.totalTokens();

                if (!"COMPLETED".equalsIgnoreCase(childResult.status())) {
                    String failReason = childResult.failureReason() != null ? childResult.failureReason() : "Subagent failed with status " + childResult.status();
                    currentStatus = "SUBAGENT_FAILED";

                    int retryCount = stepRetryCounts.getOrDefault(currentStep.stepId(), 0);
                    if (currentStep.maxRetries() != null && retryCount < currentStep.maxRetries()) {
                        stepRetryCounts.put(currentStep.stepId(), retryCount + 1);
                        continue;
                    }

                    if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                        this.stateTree.recordStepFailure(currentStep.stepId(), failReason);
                        checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + failReason;
                        currentStep = stepMap.get(currentStep.onError());
                        continue;
                    }
                    this.stateTree.recordStepFailure(currentStep.stepId(), failReason);
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, failReason);
                }

                stepOutput = childResult.finalOutput();
                this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput, currentStep.historyMode());
                checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                finalOutput = stepOutput;
            } else if (currentStep.directTool() != null && !currentStep.directTool().isBlank()) {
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
                        this.pendingApproval = new PendingApprovalInfo(runId, toolName, toolArgs, null, now());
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
                    runId, toolName, toolArgs, userId, userToken, agentName, plan.version()
                );
                PythonWorkerActivity.ToolExecutionResult toolResult = activity.executeTool(toolRequest);
                if (!toolResult.success()) {
                    currentStatus = "TOOL_FAILED";
                    String err = toolResult.error() != null ? toolResult.error() : "Direct tool execution failed";
                    int retryCount = stepRetryCounts.getOrDefault(currentStep.stepId(), 0);
                    if (currentStep.maxRetries() != null && retryCount < currentStep.maxRetries()) {
                        stepRetryCounts.put(currentStep.stepId(), retryCount + 1);
                        continue;
                    }
                    if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                        if (this.stateTree != null) {
                            this.stateTree.recordStepFailure(currentStep.stepId(), err);
                            checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        }
                        currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + err;
                        currentStep = stepMap.get(currentStep.onError());
                        continue;
                    }
                    if (this.stateTree != null) {
                        this.stateTree.recordStepFailure(currentStep.stepId(), err);
                        checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                    }
                    return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, err);
                }

                PostToolOutcome postToolOutcome = hookEngine.evaluatePostTool(hooksConfig, toolName, toolResult.output() != null ? toolResult.output().toString() : "");
                ToolOutputVirtualizer.VirtualizedOutput virtualized = outputVirtualizer.virtualize(toolName, runId, postToolOutcome.sanitizedOutput());
                stepOutput = virtualized.displayedOutput();
                if (this.stateTree != null) {
                    this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput, currentStep.historyMode());
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                }
                finalOutput = stepOutput;
            } else if (currentStep.awaitEvent() != null && !currentStep.awaitEvent().isBlank()) {
                // Asynchronous In-Flight Event Signaling (e.g. webhook callback, human external trigger, external event)
                String eventName = currentStep.awaitEvent();
                String rawCorrKey = currentStep.eventCorrelationKey() != null ? currentStep.eventCorrelationKey() : runId;
                String correlationKey = this.stateTree != null ? this.stateTree.resolveText(rawCorrKey) : rawCorrKey;
                currentStatus = "WAITING_EVENT_" + eventName;
                String lookupKey = eventName + ":" + correlationKey;

                boolean eventReceived = awaitEventSignal(lookupKey, Duration.ofHours(24));
                if (!eventReceived || !receivedEvents.containsKey(lookupKey)) {
                    currentStatus = "EVENT_TIMEOUT";
                    return new WorkflowExecutionResult(
                        runId, "FAILED", null, totalTokensAccumulated,
                        "Timed out awaiting external event '" + eventName + "' with correlation key '" + correlationKey + "'"
                    );
                }
                stepOutput = receivedEvents.remove(lookupKey);
                if (stepOutput == null) {
                    stepOutput = "{}";
                }
                if (this.stateTree != null) {
                    this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput, currentStep.historyMode());
                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                }
                finalOutput = stepOutput;
                currentStatus = "RUNNING";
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
                boolean routedViaError = false;

                while (currentTurn < maxTurns) {
                    currentTurn++;
                    PythonWorkerActivity.StepExecutionRequest stepRequest = new PythonWorkerActivity.StepExecutionRequest(
                        runId, agentName, currentStep.stepId(), currentStep.modelClass(), currentPrompt, userToken, currentStep.skill(), plan.version()
                    );

                    PythonWorkerActivity.StepExecutionResult stepResult = activity.executeModelStep(stepRequest);
                    totalTokensAccumulated += stepResult.tokensUsed();

                    if (!stepResult.isSuccess()) {
                        currentStatus = "FAILED";
                        String err = "Model step execution failed: " + currentStep.stepId();
                        int retryCount = stepRetryCounts.getOrDefault(currentStep.stepId(), 0);
                        if (currentStep.maxRetries() != null && retryCount < currentStep.maxRetries()) {
                            stepRetryCounts.put(currentStep.stepId(), retryCount + 1);
                            break;
                        }
                        if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                            if (this.stateTree != null) {
                                this.stateTree.recordStepFailure(currentStep.stepId(), err);
                                checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                            }
                            currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + err;
                            currentStep = stepMap.get(currentStep.onError());
                            routedViaError = true;
                            stepOutput = "";
                            break;
                        }
                        if (this.stateTree != null) {
                            this.stateTree.recordStepFailure(currentStep.stepId(), err);
                            checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        }
                        return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, err);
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
                            this.pendingApproval = new PendingApprovalInfo(runId, toolName, toolArguments, null, now());
                            boolean signalReceived = awaitApproval(Duration.ofHours(24));

                            if (!signalReceived || !Boolean.TRUE.equals(isApproved)) {
                                this.pendingApproval = null;
                                currentStatus = "REJECTED";
                                return new WorkflowExecutionResult(
                                    runId, "REJECTED", "Tool execution was rejected by human operator", totalTokensAccumulated, null
                                );
                            }

                            if (pendingApprovalDecision != null && pendingApprovalDecision.modifiedArguments() != null && !pendingApprovalDecision.modifiedArguments().isEmpty()) {
                                toolArguments = new HashMap<>(toolArguments);
                                toolArguments.putAll(pendingApprovalDecision.modifiedArguments());
                            }

                            this.isApproved = null;
                            this.pendingApprovalDecision = null;
                            this.pendingApproval = null;
                            currentStatus = "RUNNING";
                        }

                        // Execute tool in Python Worker Activity
                        currentStatus = "EXECUTING_TOOL";
                        PythonWorkerActivity.ToolExecutionRequest toolRequest = new PythonWorkerActivity.ToolExecutionRequest(
                            runId, toolName, toolArguments, userId, userToken, agentName, plan.version()
                        );

                        PythonWorkerActivity.ToolExecutionResult toolResult = activity.executeTool(toolRequest);
                        if (!toolResult.success()) {
                            currentStatus = "TOOL_FAILED";
                            String err = toolResult.error() != null ? toolResult.error() : "Tool call execution failed";
                            int retryCount = stepRetryCounts.getOrDefault(currentStep.stepId(), 0);
                            if (currentStep.maxRetries() != null && retryCount < currentStep.maxRetries()) {
                                stepRetryCounts.put(currentStep.stepId(), retryCount + 1);
                                continue;
                            }
                            if (currentStep.onError() != null && stepMap.containsKey(currentStep.onError())) {
                                if (this.stateTree != null) {
                                    this.stateTree.recordStepFailure(currentStep.stepId(), err);
                                    checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                                }
                                currentPrompt = currentPrompt + "\n[Step " + currentStep.stepId() + " Error]: " + err;
                                currentStep = stepMap.get(currentStep.onError());
                                routedViaError = true;
                                stepOutput = "";
                                break;
                            }
                            if (this.stateTree != null) {
                                this.stateTree.recordStepFailure(currentStep.stepId(), err);
                                checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                            }
                            return new WorkflowExecutionResult(runId, "FAILED", null, totalTokensAccumulated, err);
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
                                continue;
                            }
                        }
                        finalOutput = stepOutput;
                        if (this.stateTree != null) {
                            this.stateTree.recordStepOutput(currentStep.stepId(), stepOutput, currentStep.historyMode());
                            checkpointStep(runId, stepExecutionIndex, currentStep.stepId());
                        }
                        break;
                    }
                }

                if (routedViaError) {
                    continue; // Skip normal DAG transition and immediately execute error step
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

    private WorkflowExecutionResult dispatchChildWorkflow(
        String childRunId,
        String subagentName,
        String resolvedInput,
        String environment,
        String userId,
        ExecutionContext childContext
    ) {
        try {
            ChildWorkflowOptions childOptions = ChildWorkflowOptions.newBuilder()
                .setWorkflowId("agent-run-" + childRunId)
                .setTaskQueue(TemporalClientProvider.TASK_QUEUE)
                .build();
            AgentWorkflow childWorkflow = Workflow.newChildWorkflowStub(AgentWorkflow.class, childOptions);
            return childWorkflow.runAgent(childRunId, subagentName, resolvedInput, environment, userId, childContext);
        } catch (Throwable t) {
            // Direct unit test / simulation fallback outside Temporal workflow thread
            AgentWorkflowImpl localChild = new AgentWorkflowImpl(this.hookEngine, this.hooksConfig, this.activity);
            return localChild.runAgent(childRunId, subagentName, resolvedInput, environment, userId, childContext);
        }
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
    public void deliverExternalEvent(String eventName, String correlationKey, String payloadJson) {
        String key = eventName + ":" + correlationKey;
        this.receivedEvents.put(key, payloadJson != null ? payloadJson : "{}");
    }

    private static boolean isRunningInWorkflow() {
        try {
            Workflow.currentTimeMillis();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private long now() {
        if (isRunningInWorkflow()) {
            return Workflow.currentTimeMillis();
        }
        return System.currentTimeMillis();
    }

    private boolean awaitEventSignal(String lookupKey, Duration timeout) {
        if (isRunningInWorkflow()) {
            return Workflow.await(timeout, () -> receivedEvents.containsKey(lookupKey));
        }
        // Direct POJO unit test execution or simulation outside Temporal workflow thread
        long deadline = System.currentTimeMillis() + Math.min(timeout.toMillis(), 10000);
        while (System.currentTimeMillis() < deadline && !receivedEvents.containsKey(lookupKey)) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return receivedEvents.containsKey(lookupKey);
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
        if (isRunningInWorkflow()) {
            return Workflow.await(timeout, () -> isApproved != null);
        }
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

    private static final ObjectMapper CHECKPOINT_MAPPER = new ObjectMapper();

    private void checkpointStep(String runId, int stepIndex, String stepId) {
        if (this.stateTree != null) {
            try {
                String snapshotJson = CHECKPOINT_MAPPER.writeValueAsString(this.stateTree.getSnapshot());
                activity.recordCheckpoint(new PythonWorkerActivity.StepCheckpointRequest(
                    runId, stepIndex, stepId, snapshotJson
                ));
            } catch (Exception ignored) {
            }
        }
    }
}

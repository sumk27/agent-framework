package com.agentplatform.orchestration.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Temporal Workflow contract for resilient, long-running, multi-step agent executions.
 * Supports Human-in-the-Loop approval via Signals, Subagent Child Workflows,
 * and in-flight inspection via Queries.
 */
@WorkflowInterface
public interface AgentWorkflow {

    record WorkflowExecutionResult(
        String runId,
        String status, // "COMPLETED", "FAILED", "WAITING_APPROVAL"
        String finalOutput,
        int totalTokens,
        String failureReason
    ) {}

    /**
     * Subagent, Child Workflow, and Time-Travel Forking Execution Context.
     * Propagates recursion depth, cycle prevention call stack, userToken, shared memory mount keys,
     * starting step override, and re-hydrated state tree snapshots for time-travel execution.
     */
    record ExecutionContext(
        int callDepth,
        List<String> callStack,
        @Nullable String sharedMemoryMount,
        @Nullable String userToken,
        @Nullable String startStepId,
        @Nullable Map<String, Object> initialSeedState,
        @Nullable String forkedFromRunId
    ) {
        public ExecutionContext {
            callStack = callStack == null ? List.of() : List.copyOf(callStack);
            userToken = userToken == null ? "" : userToken;
            initialSeedState = initialSeedState == null ? null : Map.copyOf(initialSeedState);
        }

        public ExecutionContext(
            int callDepth,
            List<String> callStack,
            @Nullable String sharedMemoryMount,
            @Nullable String userToken
        ) {
            this(callDepth, callStack, sharedMemoryMount, userToken, null, null, null);
        }

        public static ExecutionContext root() {
            return new ExecutionContext(0, List.of(), null, "", null, null, null);
        }

        public static ExecutionContext rootWithToken(@Nullable String userToken) {
            return new ExecutionContext(0, List.of(), null, userToken, null, null, null);
        }

        public static ExecutionContext forked(
            String startStepId,
            Map<String, Object> initialSeedState,
            String forkedFromRunId,
            @Nullable String userToken
        ) {
            return new ExecutionContext(0, List.of(), null, userToken, startStepId, initialSeedState, forkedFromRunId);
        }

        public ExecutionContext child(String agentName, @Nullable String mount) {
            List<String> nextStack = new ArrayList<>(callStack);
            nextStack.add(agentName);
            return new ExecutionContext(callDepth + 1, nextStack, mount, userToken, null, null, null);
        }
    }

    /**
     * Interactive Human-in-the-Loop approval decision payload.
     * Enables reviewers to approve, reject, comment, and optionally modify tool arguments
     * before execution (Retool-style interactive parameter editing).
     */
    record HumanApprovalDecision(
        String approvalId,
        boolean approved,
        @Nullable String comments,
        @Nullable Map<String, Object> modifiedArguments
    ) {}

    /**
     * Snapshot of the pending action awaiting human approval.
     */
    record PendingApprovalInfo(
        String runId,
        String toolName,
        Map<String, Object> toolArguments,
        @Nullable Map<String, Object> approvalSchema,
        long requestedAtMs
    ) {}

    @WorkflowMethod
    WorkflowExecutionResult runAgent(
        String runId,
        String agentName,
        String initialPrompt,
        String environment,
        String userId,
        @Nullable ExecutionContext executionContext
    );

    @SignalMethod
    void submitHumanApproval(String approvalId, boolean approved);

    @SignalMethod
    void submitApprovalDecision(HumanApprovalDecision decision);

    @SignalMethod
    void deliverExternalEvent(String eventName, String correlationKey, String payloadJson);

    @QueryMethod
    String getCurrentStatus();

    @QueryMethod
    @Nullable
    PendingApprovalInfo getPendingApproval();

    @QueryMethod
    Map<String, Object> getStateTreeSnapshot();
}

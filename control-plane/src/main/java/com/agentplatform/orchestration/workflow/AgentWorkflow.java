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
     * Subagent and Child Workflow Execution Context.
     * Propagates recursion depth, cycle prevention call stack, userToken, and shared memory mount keys.
     */
    record ExecutionContext(
        int callDepth,
        List<String> callStack,
        @Nullable String sharedMemoryMount,
        @Nullable String userToken
    ) {
        public ExecutionContext {
            callStack = callStack == null ? List.of() : List.copyOf(callStack);
            userToken = userToken == null ? "" : userToken;
        }

        public static ExecutionContext root() {
            return new ExecutionContext(0, List.of(), null, "");
        }

        public static ExecutionContext rootWithToken(@Nullable String userToken) {
            return new ExecutionContext(0, List.of(), null, userToken);
        }

        public ExecutionContext child(String agentName, @Nullable String mount) {
            List<String> nextStack = new ArrayList<>(callStack);
            nextStack.add(agentName);
            return new ExecutionContext(callDepth + 1, nextStack, mount, userToken);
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

    @QueryMethod
    String getCurrentStatus();

    @QueryMethod
    @Nullable
    PendingApprovalInfo getPendingApproval();

    @QueryMethod
    Map<String, Object> getStateTreeSnapshot();
}

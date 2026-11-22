package com.agentplatform.orchestration.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Temporal Workflow contract for resilient, long-running, multi-step agent executions.
 * Supports Human-in-the-Loop approval via Signals and in-flight inspection via Queries.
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
        String userToken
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

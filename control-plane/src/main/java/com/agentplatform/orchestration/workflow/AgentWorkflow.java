package com.agentplatform.orchestration.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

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

    @QueryMethod
    String getCurrentStatus();
}

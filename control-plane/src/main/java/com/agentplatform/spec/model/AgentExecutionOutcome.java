package com.agentplatform.spec.model;

import java.util.List;
import java.util.Map;

/**
 * Sealed outcome hierarchy for agent turn execution.
 * Enables exhaustive pattern-matching switches with zero unhandled states.
 */
public sealed interface AgentExecutionOutcome {

    record Success(
        String runId,
        String outputContent,
        int totalTokens,
        long durationMs
    ) implements AgentExecutionOutcome {}

    record ToolCallRequested(
        String runId,
        String toolName,
        Map<String, Object> arguments,
        boolean requiresApproval
    ) implements AgentExecutionOutcome {}

    record AuthChallengeRequired(
        String runId,
        String mcpName,
        String authUrl,
        List<String> requiredScopes
    ) implements AgentExecutionOutcome {}

    record VerificationFailed(
        String runId,
        String testId,
        String failureReason
    ) implements AgentExecutionOutcome {}

    record Failed(
        String runId,
        String errorCode,
        String errorMessage,
        boolean retryable
    ) implements AgentExecutionOutcome {}
}

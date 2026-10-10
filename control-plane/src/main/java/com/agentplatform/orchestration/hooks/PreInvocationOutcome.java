package com.agentplatform.orchestration.hooks;

import java.util.List;

/**
 * Outcome of PreInvocation lifecycle hook execution.
 * Encapsulates the prompt enriched with RAG context or ephemeral safety policies.
 */
public record PreInvocationOutcome(
    String effectivePrompt,
    boolean ragContextInjected,
    List<String> appliedInjections
) {
    public PreInvocationOutcome {
        appliedInjections = appliedInjections == null ? List.of() : List.copyOf(appliedInjections);
    }
}

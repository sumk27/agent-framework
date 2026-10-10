package com.agentplatform.orchestration.hooks;

import java.util.List;

/**
 * Outcome of PostInvocation lifecycle hook execution.
 * Encapsulates model output validation results.
 */
public record PostInvocationOutcome(
    String finalOutput,
    boolean valid,
    List<String> validationMessages
) {
    public PostInvocationOutcome {
        validationMessages = validationMessages == null ? List.of() : List.copyOf(validationMessages);
    }
}

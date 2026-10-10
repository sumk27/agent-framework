package com.agentplatform.spec.model;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

/**
 * Declarative definition of a PreInvocation lifecycle hook.
 * Actions: INJECT_RAG_CONTEXT, INJECT_EPHEMERAL_PROMPT, ENFORCE_TOKEN_BUDGET.
 */
public record PreInvocationHookDef(
    @NotBlank String action,
    @Nullable String promptInjection
) {
    public static PreInvocationHookDef injectRagContext() {
        return new PreInvocationHookDef("INJECT_RAG_CONTEXT", null);
    }
}

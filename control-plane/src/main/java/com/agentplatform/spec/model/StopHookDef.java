package com.agentplatform.spec.model;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

/**
 * Declarative definition of a Stop lifecycle hook.
 * Actions: ENFORCE_TESTS_PASSING, RUN_CLEANUP, BLOCK_UNTIL_VERIFIED.
 */
public record StopHookDef(
    @NotBlank String action,
    @Nullable String failureMessage
) {
    public static StopHookDef enforceTestsPassing(String failureMessage) {
        return new StopHookDef("ENFORCE_TESTS_PASSING", failureMessage);
    }
}

package com.agentplatform.spec.model;

import jakarta.validation.constraints.NotBlank;

/**
 * Declarative definition of a PostInvocation lifecycle hook.
 * Actions: VALIDATE_OUTPUT, DETECT_HALLUCINATION, FORCE_CONTINUE.
 */
public record PostInvocationHookDef(
    @NotBlank String action
) {}

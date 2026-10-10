package com.agentplatform.spec.model;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

/**
 * Declarative definition of a PostToolUse lifecycle hook.
 * Matches tools by regex and enforces post-execution actions: REDACT_SECRETS, AUDIT_LOG, AUTO_FORMAT.
 */
public record PostToolHookDef(
    @NotBlank String matcher,
    @NotBlank String action,
    @Nullable String config
) {
    public static PostToolHookDef redactSecrets(String matcher) {
        return new PostToolHookDef(matcher, "REDACT_SECRETS", null);
    }
}

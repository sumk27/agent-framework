package com.agentplatform.spec.model;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;
import java.util.Map;

/**
 * Declarative definition of a PreToolUse lifecycle hook.
 * Matches tools by regex and enforces deterministic actions: ALLOW, DENY, ASK_APPROVAL, REWRITE.
 */
public record PreToolHookDef(
    @NotBlank String matcher,
    @NotBlank String action,
    @Nullable String reason,
    Map<String, String> overwrite
) {
    public PreToolHookDef {
        overwrite = overwrite == null ? Map.of() : Map.copyOf(overwrite);
    }

    public static PreToolHookDef deny(String matcher, String reason) {
        return new PreToolHookDef(matcher, "DENY", reason, Map.of());
    }

    public static PreToolHookDef askApproval(String matcher, String reason) {
        return new PreToolHookDef(matcher, "ASK_APPROVAL", reason, Map.of());
    }
}

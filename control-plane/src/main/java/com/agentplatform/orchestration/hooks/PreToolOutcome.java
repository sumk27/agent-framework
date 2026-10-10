package com.agentplatform.orchestration.hooks;

import java.util.Map;

/**
 * Sealed outcome hierarchy for PreToolUse lifecycle hook evaluation.
 * Enforces deterministic decision branches: Allowed, Denied, RequiresApproval, Rewritten.
 */
public sealed interface PreToolOutcome {

    record Allowed() implements PreToolOutcome {}

    record Denied(String reason) implements PreToolOutcome {}

    record RequiresApproval(String reason) implements PreToolOutcome {}

    record Rewritten(Map<String, Object> modifiedArguments) implements PreToolOutcome {
        public Rewritten {
            modifiedArguments = modifiedArguments == null ? Map.of() : Map.copyOf(modifiedArguments);
        }
    }

    default boolean isAllowed() {
        return this instanceof Allowed;
    }

    default boolean isDenied() {
        return this instanceof Denied;
    }

    default boolean requiresApproval() {
        return this instanceof RequiresApproval;
    }

    default boolean isRewritten() {
        return this instanceof Rewritten;
    }
}

package com.agentplatform.orchestration.hooks;

import org.jspecify.annotations.Nullable;

/**
 * Sealed outcome hierarchy for Stop lifecycle hook evaluation.
 * Enforces pre-stop assertions (e.g., test verification passes before session close).
 */
public sealed interface StopOutcome {

    record Allowed() implements StopOutcome {}

    record Blocked(String reason) implements StopOutcome {}

    default boolean isAllowed() {
        return this instanceof Allowed;
    }

    default boolean isBlocked() {
        return this instanceof Blocked;
    }

    default @Nullable String reason() {
        if (this instanceof Blocked b) {
            return b.reason();
        }
        return null;
    }
}

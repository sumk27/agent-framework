package com.agentplatform.messaging.trigger;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Decoupled Functional Interface for launching agent executions from event triggers.
 * Eliminates circular dependencies between messaging and presentation/controller layers.
 */
@NullMarked
@FunctionalInterface
public interface AgentRunLauncher {

    record RunLaunchResult(
        boolean success,
        @Nullable String runId,
        @Nullable String error
    ) {
        public static RunLaunchResult success(String runId) {
            return new RunLaunchResult(true, runId, null);
        }

        public static RunLaunchResult failure(String error) {
            return new RunLaunchResult(false, null, error);
        }
    }

    RunLaunchResult launchRun(String agentName, String prompt, Map<String, Object> input);
}

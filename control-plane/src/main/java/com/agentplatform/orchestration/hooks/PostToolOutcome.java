package com.agentplatform.orchestration.hooks;

import java.util.List;

/**
 * Outcome of PostToolUse lifecycle hook execution.
 * Encapsulates secret-scrubbed output and audit log entries.
 */
public record PostToolOutcome(
    String sanitizedOutput,
    boolean secretsRedacted,
    List<String> auditLogs
) {
    public PostToolOutcome {
        auditLogs = auditLogs == null ? List.of() : List.copyOf(auditLogs);
    }
}

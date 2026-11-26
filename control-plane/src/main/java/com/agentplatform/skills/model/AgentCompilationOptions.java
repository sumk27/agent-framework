package com.agentplatform.skills.model;

import com.agentplatform.spec.model.SinkDef;
import com.agentplatform.spec.model.TriggerDef;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Optional override configuration when promoting a Skill into an autonomous Agent.
 */
public record AgentCompilationOptions(
    @Nullable String environment,
    @Nullable String ownerGroup,
    @Nullable String modelProvider,
    @Nullable String modelName,
    @Nullable Double temperature,
    @Nullable Integer maxTokens,
    List<TriggerDef> additionalTriggers,
    List<SinkDef> additionalSinks,
    @Nullable String executionMode
) {
    public AgentCompilationOptions {
        additionalTriggers = additionalTriggers != null ? List.copyOf(additionalTriggers) : List.of();
        additionalSinks = additionalSinks != null ? List.copyOf(additionalSinks) : List.of();
    }

    public static AgentCompilationOptions defaults() {
        return new AgentCompilationOptions(
            "prod",
            "platform-engineers",
            "openai",
            "gpt-4o-mini",
            0.1,
            2000,
            List.of(),
            List.of(),
            "tool_calling"
        );
    }
}

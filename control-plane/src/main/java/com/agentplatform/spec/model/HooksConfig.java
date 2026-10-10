package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;

/**
 * Declarative configuration for lifecycle hooks in AgentSpec.
 */
public record HooksConfig(
    @JsonProperty("preToolUse")
    List<@Valid PreToolHookDef> preToolUse,

    @JsonProperty("postToolUse")
    List<@Valid PostToolHookDef> postToolUse,

    @JsonProperty("preInvocation")
    List<@Valid PreInvocationHookDef> preInvocation,

    @JsonProperty("postInvocation")
    List<@Valid PostInvocationHookDef> postInvocation,

    @JsonProperty("stop")
    List<@Valid StopHookDef> stop
) {
    public HooksConfig {
        preToolUse = preToolUse == null ? List.of() : List.copyOf(preToolUse);
        postToolUse = postToolUse == null ? List.of() : List.copyOf(postToolUse);
        preInvocation = preInvocation == null ? List.of() : List.copyOf(preInvocation);
        postInvocation = postInvocation == null ? List.of() : List.copyOf(postInvocation);
        stop = stop == null ? List.of() : List.copyOf(stop);
    }

    public static HooksConfig empty() {
        return new HooksConfig(List.of(), List.of(), List.of(), List.of(), List.of());
    }
}

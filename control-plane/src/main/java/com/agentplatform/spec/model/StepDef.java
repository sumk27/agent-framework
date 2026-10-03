package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * Definition of a single step / node in the agent execution flow.
 */
public record StepDef(
    @NotBlank
    String id,
    
    @NotBlank
    @JsonProperty("modelClass")
    String modelClass,
    
    @JsonProperty("systemPrompt")
    String systemPrompt,
    
    List<String> tools,
    
    @JsonProperty("timeoutSeconds")
    int timeoutSeconds
) {
    public StepDef {
        tools = tools == null ? List.of() : List.copyOf(tools);
        timeoutSeconds = timeoutSeconds <= 0 ? 60 : timeoutSeconds;
    }
}

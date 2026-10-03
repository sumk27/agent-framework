package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;

/**
 * Definition of a local Python tool (either script entrypoint or inline python code).
 */
public record LocalToolDef(
    @NotBlank
    String name,
    
    String entrypoint,
    
    @JsonProperty("inlineCode")
    String inlineCode,
    
    @NotBlank
    String description,
    
    @JsonProperty("parametersSchema")
    Map<String, Object> parametersSchema,
    
    @JsonProperty("requireApproval")
    boolean requireApproval,
    
    @JsonProperty("timeoutSeconds")
    int timeoutSeconds,

    @JsonProperty("healthCheckEntrypoint")
    @org.jspecify.annotations.Nullable
    String healthCheckEntrypoint
) {
    public LocalToolDef {
        parametersSchema = parametersSchema == null ? Map.of() : Map.copyOf(parametersSchema);
        timeoutSeconds = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
    }
}

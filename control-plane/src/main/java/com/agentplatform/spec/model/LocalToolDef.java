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
    String healthCheckEntrypoint,

    @JsonProperty("approvalSchema")
    @org.jspecify.annotations.Nullable
    Map<String, Object> approvalSchema
) {
    public LocalToolDef(
        String name,
        String entrypoint,
        String inlineCode,
        String description,
        Map<String, Object> parametersSchema,
        boolean requireApproval,
        int timeoutSeconds,
        @org.jspecify.annotations.Nullable String healthCheckEntrypoint
    ) {
        this(name, entrypoint, inlineCode, description, parametersSchema, requireApproval, timeoutSeconds, healthCheckEntrypoint, null);
    }

    public LocalToolDef {
        parametersSchema = parametersSchema == null ? Map.of() : Map.copyOf(parametersSchema);
        approvalSchema = approvalSchema == null ? null : Map.copyOf(approvalSchema);
        timeoutSeconds = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
    }
}

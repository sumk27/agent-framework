package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;
import java.util.Map;

/**
 * Definition of a local Python tool (either script entrypoint or inline python code).
 */
public record LocalToolDef(
    @NotBlank
    String name,
    
    @Nullable
    String entrypoint,
    
    @JsonProperty("inlineCode")
    @Nullable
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
    @Nullable
    String healthCheckEntrypoint,

    @JsonProperty("approvalSchema")
    @Nullable
    Map<String, Object> approvalSchema
) {
    public LocalToolDef(
        String name,
        @Nullable String entrypoint,
        @Nullable String inlineCode,
        String description,
        Map<String, Object> parametersSchema,
        boolean requireApproval,
        int timeoutSeconds,
        @Nullable String healthCheckEntrypoint
    ) {
        this(name, entrypoint, inlineCode, description, parametersSchema, requireApproval, timeoutSeconds, healthCheckEntrypoint, null);
    }

    public LocalToolDef {
        parametersSchema = parametersSchema == null ? Map.of() : Map.copyOf(parametersSchema);
        approvalSchema = approvalSchema == null ? null : Map.copyOf(approvalSchema);
        timeoutSeconds = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
    }
}

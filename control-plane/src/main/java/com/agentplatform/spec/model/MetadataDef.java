package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * Immutable metadata describing an agent.
 */
public record MetadataDef(
    @NotBlank(message = "Agent name must not be blank")
    String name,
    
    @NotBlank(message = "Version must not be blank")
    String version,
    
    @JsonProperty("baseVersion")
    String baseVersion,
    
    String environment,
    String author,
    String description,
    List<String> tags
) {
    public MetadataDef {
        tags = tags == null ? List.of() : List.copyOf(tags);
        environment = (environment == null || environment.isBlank()) ? "dev" : environment;
    }
}

package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * Definition of an abstract model class (e.g. FAST_CHEAP, REASONING_HEAVY).
 */
public record ModelClassDef(
    @NotBlank
    String provider,
    
    @NotBlank
    @JsonProperty("modelName")
    String modelName,
    
    double temperature,
    
    @JsonProperty("topP")
    Double topP,
    
    @JsonProperty("maxTokens")
    Integer maxTokens,
    
    @JsonProperty("fallbackChain")
    List<String> fallbackChain,
    
    @JsonProperty("apiKeyRef")
    String apiKeyRef
) {
    public ModelClassDef {
        fallbackChain = fallbackChain == null ? List.of() : List.copyOf(fallbackChain);
    }
}

package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;
import java.util.List;

/**
 * Definition of an abstract model class (e.g. FAST_CHEAP, REASONING_HEAVY).
 * Supports both standalone inline definitions and catalog references ('ref:') with field-level overrides.
 */
public record ModelClassDef(
    @JsonProperty("provider")
    @Nullable
    String provider,
    
    @JsonProperty("modelName")
    @Nullable
    String modelName,
    
    @JsonProperty("temperature")
    @Nullable
    Double temperature,
    
    @JsonProperty("topP")
    @Nullable
    Double topP,
    
    @JsonProperty("maxTokens")
    @Nullable
    Integer maxTokens,
    
    @JsonProperty("fallbackChain")
    List<String> fallbackChain,
    
    @JsonProperty("apiKeyRef")
    @Nullable
    String apiKeyRef,

    @JsonProperty("baseUrl")
    @Nullable
    String baseUrl,

    @JsonProperty("ref")
    @Nullable
    String ref
) {
    public ModelClassDef(
        String provider,
        String modelName,
        double temperature,
        Double topP,
        Integer maxTokens,
        List<String> fallbackChain,
        String apiKeyRef
    ) {
        this(provider, modelName, temperature, topP, maxTokens, fallbackChain, apiKeyRef, null, null);
    }

    public ModelClassDef(
        String provider,
        String modelName,
        double temperature,
        Double topP,
        Integer maxTokens,
        List<String> fallbackChain,
        String apiKeyRef,
        @Nullable String baseUrl
    ) {
        this(provider, modelName, temperature, topP, maxTokens, fallbackChain, apiKeyRef, baseUrl, null);
    }

    public ModelClassDef {
        fallbackChain = fallbackChain == null ? List.of() : List.copyOf(fallbackChain);
    }

    public double effectiveTemperature() {
        return temperature != null ? temperature : 0.7;
    }

    public int effectiveMaxTokens() {
        return maxTokens != null ? maxTokens : 2048;
    }

    public String effectiveProvider() {
        return provider != null ? provider : "openai";
    }

    public String effectiveModelName() {
        return modelName != null ? modelName : "gpt-4o-mini";
    }

    /**
     * Overlays local one-off overrides on top of a baseline catalog definition.
     */
    public ModelClassDef mergeWithBaseline(ModelClassDef baseline) {
        return new ModelClassDef(
            this.provider != null ? this.provider : baseline.provider(),
            this.modelName != null ? this.modelName : baseline.modelName(),
            this.temperature != null ? this.temperature : baseline.temperature(),
            this.topP != null ? this.topP : baseline.topP(),
            this.maxTokens != null ? this.maxTokens : baseline.maxTokens(),
            !this.fallbackChain.isEmpty() ? this.fallbackChain : baseline.fallbackChain(),
            this.apiKeyRef != null ? this.apiKeyRef : baseline.apiKeyRef(),
            this.baseUrl != null ? this.baseUrl : baseline.baseUrl(),
            this.ref != null ? this.ref : baseline.ref()
        );
    }
}

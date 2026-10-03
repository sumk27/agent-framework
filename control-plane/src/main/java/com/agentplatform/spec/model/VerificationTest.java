package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * An automated pre-deployment golden test case.
 */
public record VerificationTest(
    @NotBlank
    @JsonProperty("testId")
    String testId,
    
    @NotBlank
    @JsonProperty("inputPrompt")
    String inputPrompt,
    
    @JsonProperty("expectedToolCalls")
    List<String> expectedToolCalls,
    
    @JsonProperty("expectedOutputContains")
    String expectedOutputContains,
    
    @JsonProperty("maxSteps")
    int maxSteps,
    
    @JsonProperty("maxCostUsd")
    double maxCostUsd
) {
    public VerificationTest {
        expectedToolCalls = expectedToolCalls == null ? List.of() : List.copyOf(expectedToolCalls);
        maxSteps = maxSteps <= 0 ? 5 : maxSteps;
        maxCostUsd = maxCostUsd <= 0.0 ? 0.10 : maxCostUsd;
    }
}

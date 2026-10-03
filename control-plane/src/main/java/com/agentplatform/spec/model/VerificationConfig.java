package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;

/**
 * Pre-deployment verification suite configuration.
 */
public record VerificationConfig(
    @JsonProperty("preDeployTests")
    List<@Valid VerificationTest> preDeployTests
) {
    public VerificationConfig {
        preDeployTests = preDeployTests == null ? List.of() : List.copyOf(preDeployTests);
    }

    public static VerificationConfig empty() {
        return new VerificationConfig(List.of());
    }
}

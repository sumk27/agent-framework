package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Spec-driven OpenTelemetry & metrics configuration.
 */
public record TelemetryConfig(
    boolean enabled,
    List<String> exporters,
    
    @JsonProperty("sampleRate")
    double sampleRate
) {
    public TelemetryConfig {
        exporters = exporters == null ? List.of("otel", "prometheus") : List.copyOf(exporters);
        sampleRate = sampleRate <= 0.0 ? 1.0 : sampleRate;
    }

    public static TelemetryConfig defaultEnabled() {
        return new TelemetryConfig(true, List.of("otel", "prometheus"), 1.0);
    }
}

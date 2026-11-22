package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * Declarative Cron & Recurring Autonomous Agent Schedule Configuration.
 */
public record ScheduleConfig(
    @JsonProperty("enabled")
    boolean enabled,

    @JsonProperty("cron")
    String cron,

    @JsonProperty("timezone")
    String timezone,

    @JsonProperty("defaultPrompt")
    @Nullable
    String defaultPrompt,

    @JsonProperty("catchupWindowSeconds")
    long catchupWindowSeconds
) {
    public ScheduleConfig {
        timezone = (timezone == null || timezone.isBlank()) ? "UTC" : timezone;
        catchupWindowSeconds = catchupWindowSeconds <= 0 ? 3600 : catchupWindowSeconds;
        cron = cron == null ? "" : cron;
    }

    public static ScheduleConfig empty() {
        return new ScheduleConfig(false, "", "UTC", null, 3600);
    }
}

package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Declarative configuration for notifications in AgentSpec.
 * Allows agents to declare specific notifier channels by name and filter events.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NotificationConfig(
    @JsonProperty("channels")
    List<String> channels,

    @JsonProperty("events")
    List<String> events
) {
    public NotificationConfig {
        channels = channels == null ? List.of() : List.copyOf(channels);
        events = events == null ? List.of() : List.copyOf(events);
    }

    public static NotificationConfig empty() {
        return new NotificationConfig(List.of(), List.of());
    }

    public boolean isEventEnabled(String eventName) {
        return events.isEmpty() || events.contains(eventName) || events.contains("*");
    }
}

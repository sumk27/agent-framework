package com.agentplatform.notification;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Enterprise Config-Driven Notifier Channel Definition.
 * Allows teams to register webhook endpoints, Slack channels, Microsoft Teams webhooks,
 * email lists, PagerDuty services, or custom notification implementors.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NotificationChannelDef(
    @JsonProperty("id") String id,
    @JsonProperty("name") String name,
    @JsonProperty("tenantId") String tenantId,
    @JsonProperty("type") ChannelType type,
    @JsonProperty("endpoint") String endpoint,
    @JsonProperty("ownerGroup") @Nullable String ownerGroup,
    @JsonProperty("isDefault") boolean isDefault,
    @JsonProperty("subscribedEvents") List<String> subscribedEvents,
    @JsonProperty("headers") Map<String, String> headers,
    @JsonProperty("enabled") boolean enabled,
    @JsonProperty("createdAt") Instant createdAt
) {
    public enum ChannelType {
        SLACK,
        TEAMS,
        EMAIL,
        WEBHOOK,
        PAGERDUTY,
        CUSTOM
    }

    public NotificationChannelDef {
        subscribedEvents = subscribedEvents == null ? List.of() : List.copyOf(subscribedEvents);
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public boolean matchesEvent(String eventType) {
        return subscribedEvents.isEmpty() || subscribedEvents.contains(eventType) || subscribedEvents.contains("*");
    }

    public static NotificationChannelDef slack(
            String id,
            String name,
            String tenantId,
            String webhookUrl,
            @Nullable String ownerGroup,
            boolean isDefault,
            List<String> subscribedEvents) {
        return new NotificationChannelDef(
                id, name, tenantId, ChannelType.SLACK, webhookUrl, ownerGroup, isDefault,
                subscribedEvents, Map.of(), true, Instant.now());
    }

    public static NotificationChannelDef teams(
            String id,
            String name,
            String tenantId,
            String webhookUrl,
            @Nullable String ownerGroup,
            boolean isDefault,
            List<String> subscribedEvents) {
        return new NotificationChannelDef(
                id, name, tenantId, ChannelType.TEAMS, webhookUrl, ownerGroup, isDefault,
                subscribedEvents, Map.of(), true, Instant.now());
    }

    public static NotificationChannelDef email(
            String id,
            String name,
            String tenantId,
            String emailOrEndpoint,
            @Nullable String ownerGroup,
            boolean isDefault,
            List<String> subscribedEvents) {
        return new NotificationChannelDef(
                id, name, tenantId, ChannelType.EMAIL, emailOrEndpoint, ownerGroup, isDefault,
                subscribedEvents, Map.of(), true, Instant.now());
    }

    public static NotificationChannelDef webhook(
            String id,
            String name,
            String tenantId,
            String targetUrl,
            @Nullable String ownerGroup,
            boolean isDefault,
            Map<String, String> headers) {
        return new NotificationChannelDef(
                id, name, tenantId, ChannelType.WEBHOOK, targetUrl, ownerGroup, isDefault,
                List.of(), headers, true, Instant.now());
    }

    public static NotificationChannelDef pagerduty(
            String id,
            String name,
            String tenantId,
            String routingKey,
            @Nullable String ownerGroup,
            boolean isDefault,
            List<String> subscribedEvents) {
        return new NotificationChannelDef(
                id, name, tenantId, ChannelType.PAGERDUTY, routingKey, ownerGroup, isDefault,
                subscribedEvents, Map.of(), true, Instant.now());
    }
}

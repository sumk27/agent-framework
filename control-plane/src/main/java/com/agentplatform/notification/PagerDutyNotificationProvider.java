package com.agentplatform.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Enterprise PagerDuty Notification Implementor.
 * Dispatches high-urgency incidents to PagerDuty Events API v2.
 */
@Component
public class PagerDutyNotificationProvider implements NotificationChannelProvider {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public PagerDutyNotificationProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public PagerDutyNotificationProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public NotificationChannelDef.ChannelType channelType() {
        return NotificationChannelDef.ChannelType.PAGERDUTY;
    }

    @Override
    public void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        Map<String, Object> pdPayload = new LinkedHashMap<>();
        pdPayload.put("routing_key", channel.endpoint());
        pdPayload.put("event_action", "trigger");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", event.title() + " - " + event.summary());
        payload.put("severity", "error");
        payload.put("source", "agentplatform/" + event.agentName());
        payload.put("custom_details", event.details());

        pdPayload.put("payload", payload);

        String json = objectMapper.writeValueAsString(pdPayload);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://events.pagerduty.com/v2/enqueue"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("User-Agent", "AgentPlatform-PagerDutyNotifier/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("PagerDuty API returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }
}

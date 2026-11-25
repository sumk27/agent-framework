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
 * Enterprise Generic Webhook Notification Implementor.
 * Dispatches structured JSON event payloads to arbitrary HTTP endpoints with custom headers and authentication tokens.
 */
@Component
public class WebhookNotificationProvider implements NotificationChannelProvider {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public WebhookNotificationProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public WebhookNotificationProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public NotificationChannelDef.ChannelType channelType() {
        return NotificationChannelDef.ChannelType.WEBHOOK;
    }

    @Override
    public void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", event.id());
        payload.put("eventType", event.eventType());
        payload.put("tenantId", event.tenantId());
        payload.put("agentName", event.agentName());
        payload.put("branch", event.branch());
        payload.put("version", event.version());
        payload.put("title", event.title());
        payload.put("summary", event.summary());
        payload.put("actorId", event.actorId());
        payload.put("ownerGroup", event.ownerGroup());
        payload.put("deepLink", event.deepLink());
        payload.put("details", event.details());
        payload.put("timestamp", event.timestamp().toString());

        String json = objectMapper.writeValueAsString(payload);

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(channel.endpoint()))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("User-Agent", "AgentPlatform-EnterpriseNotifier/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(json));

        for (Map.Entry<String, String> header : channel.headers().entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("Webhook endpoint returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }
}

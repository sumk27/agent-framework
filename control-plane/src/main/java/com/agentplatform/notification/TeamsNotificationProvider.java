package com.agentplatform.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Enterprise Microsoft Teams Notification Implementor.
 * Dispatches modern Adaptive Cards (version 1.4) to MS Teams Incoming Webhooks or Power Automate workflows.
 */
@Component
public class TeamsNotificationProvider implements NotificationChannelProvider {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public TeamsNotificationProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public TeamsNotificationProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public NotificationChannelDef.ChannelType channelType() {
        return NotificationChannelDef.ChannelType.TEAMS;
    }

    @Override
    public void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        Map<String, Object> teamsPayload = formatAdaptiveCardPayload(event);
        String json = objectMapper.writeValueAsString(teamsPayload);

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(channel.endpoint()))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("User-Agent", "AgentPlatform-TeamsNotifier/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(json));

        for (Map.Entry<String, String> header : channel.headers().entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("Microsoft Teams Webhook returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private Map<String, Object> formatAdaptiveCardPayload(NotificationEvent event) {
        // Construct standard MS Teams Adaptive Card envelope
        Map<String, Object> adaptiveCard = new LinkedHashMap<>();
        adaptiveCard.put("$schema", "http://adaptivecards.io/schemas/adaptive-card.json");
        adaptiveCard.put("type", "AdaptiveCard");
        adaptiveCard.put("version", "1.4");
        adaptiveCard.put("msteams", Map.of("width", "Full"));

        List<Map<String, Object>> body = new ArrayList<>();

        // 1. Title TextBlock
        body.add(Map.of(
                "type", "TextBlock",
                "text", event.title(),
                "weight", "Bolder",
                "size", "Medium",
                "wrap", true
        ));

        // 2. Summary TextBlock
        body.add(Map.of(
                "type", "TextBlock",
                "text", event.summary(),
                "wrap", true,
                "spacing", "Small"
        ));

        // 3. Facts Key-Value Set
        List<Map<String, String>> facts = new ArrayList<>();
        facts.add(Map.of("title", "Agent:", "value", event.agentName()));
        facts.add(Map.of("title", "Event:", "value", event.eventType()));
        if (event.branch() != null) {
            facts.add(Map.of("title", "Branch:", "value", event.branch() + (event.version() != null ? " (v" + event.version() + ")" : "")));
        }
        if (event.actorId() != null) {
            facts.add(Map.of("title", "Initiator:", "value", event.actorId()));
        }
        if (event.ownerGroup() != null) {
            facts.add(Map.of("title", "Team:", "value", event.ownerGroup()));
        }
        facts.add(Map.of("title", "Timestamp:", "value", event.timestamp().toString()));

        body.add(Map.of(
                "type", "FactSet",
                "facts", facts,
                "spacing", "Medium"
        ));

        adaptiveCard.put("body", body);

        // 4. Action button if deepLink is present
        if (event.deepLink() != null && !event.deepLink().isBlank()) {
            adaptiveCard.put("actions", List.of(
                    Map.of(
                            "type", "Action.OpenUrl",
                            "title", "Review & Sign Off",
                            "url", event.deepLink(),
                            "style", "positive"
                    )
            ));
        }

        // Teams Webhook message wrapper
        return Map.of(
                "type", "message",
                "attachments", List.of(
                        Map.of(
                                "contentType", "application/vnd.microsoft.card.adaptive",
                                "content", adaptiveCard
                        )
                )
        );
    }
}

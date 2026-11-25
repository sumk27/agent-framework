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
import java.util.List;
import java.util.Map;

/**
 * Enterprise Slack Notification Implementor.
 * Dispatches rich Slack Block Kit cards with interactive links and markdown details.
 */
@Component
public class SlackNotificationProvider implements NotificationChannelProvider {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public SlackNotificationProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public SlackNotificationProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public NotificationChannelDef.ChannelType channelType() {
        return NotificationChannelDef.ChannelType.SLACK;
    }

    @Override
    public void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        Map<String, Object> slackPayload = formatSlackBlocks(event);
        String json = objectMapper.writeValueAsString(slackPayload);

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(channel.endpoint()))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("User-Agent", "AgentPlatform-SlackNotifier/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(json));

        for (Map.Entry<String, String> header : channel.headers().entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("Slack API returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private Map<String, Object> formatSlackBlocks(NotificationEvent event) {
        List<Map<String, Object>> blocks = new ArrayList<>();

        // 1. Header Block
        blocks.add(Map.of(
                "type", "header",
                "text", Map.of(
                        "type", "plain_text",
                        "text", truncate(event.title(), 150),
                        "emoji", true
                )
        ));

        // 2. Section Block with Markdown Details
        StringBuilder sb = new StringBuilder();
        sb.append("*Agent:* `").append(event.agentName()).append("`\n");
        if (event.branch() != null) {
            sb.append("*Branch:* `").append(event.branch()).append("` (v").append(event.version() != null ? event.version() : "latest").append(")\n");
        }
        if (event.actorId() != null) {
            sb.append("*Initiator:* `").append(event.actorId()).append("`\n");
        }
        if (event.ownerGroup() != null) {
            sb.append("*Team:* `").append(event.ownerGroup()).append("`\n");
        }
        sb.append("\n").append(event.summary());

        blocks.add(Map.of(
                "type", "section",
                "text", Map.of(
                        "type", "mrkdwn",
                        "text", sb.toString()
                )
        ));

        // 3. Action Button Block if deepLink is present
        if (event.deepLink() != null && !event.deepLink().isBlank()) {
            blocks.add(Map.of(
                    "type", "actions",
                    "elements", List.of(
                            Map.of(
                                    "type", "button",
                                    "text", Map.of("type", "plain_text", "text", "Review & Sign Off"),
                                    "url", event.deepLink(),
                                    "style", "primary"
                            )
                    )
            ));
        }

        return Map.of(
                "text", event.title() + ": " + event.summary(),
                "blocks", blocks
        );
    }

    private String truncate(String text, int maxLength) {
        if (text.length() <= maxLength) return text;
        return text.substring(0, maxLength - 3) + "...";
    }
}

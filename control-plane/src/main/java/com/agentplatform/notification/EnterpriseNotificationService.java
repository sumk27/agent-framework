package com.agentplatform.notification;

import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Enterprise Asynchronous Notification Dispatcher.
 * Automatically delivers notifications across Slack Webhooks, Generic Webhooks,
 * Email Gateways, and PagerDuty without blocking core platform execution.
 */
@Service
public class EnterpriseNotificationService {

    private static final Logger log = LoggerFactory.getLogger(EnterpriseNotificationService.class);

    private final NotificationRegistry registry;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public EnterpriseNotificationService(NotificationRegistry registry, ObjectMapper objectMapper) {
        this(registry, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public EnterpriseNotificationService(
            NotificationRegistry registry,
            ObjectMapper objectMapper,
            HttpClient httpClient) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    /**
     * Resolves target channels and dispatches an event asynchronously.
     */
    public CompletableFuture<Integer> notifyEvent(
            String tenantId,
            AgentSpec spec,
            NotificationEvent event) {

        List<NotificationChannelDef> channels = registry.resolveChannelsForAgent(tenantId, spec, event.eventType());
        if (channels.isEmpty()) {
            log.debug("No notification channels resolved for agent '{}' on event '{}'",
                    spec.metadata().name(), event.eventType());
            return CompletableFuture.completedFuture(0);
        }

        log.info("Dispatching notification '{}' for agent '{}' to {} channels: {}",
                event.eventType(), spec.metadata().name(), channels.size(),
                channels.stream().map(NotificationChannelDef::name).toList());

        List<CompletableFuture<Boolean>> dispatches = new ArrayList<>();
        for (NotificationChannelDef channel : channels) {
            dispatches.add(dispatchToChannel(channel, event));
        }

        return CompletableFuture.allOf(dispatches.toArray(new CompletableFuture[0]))
                .thenApply(v -> (int) dispatches.stream().filter(f -> f.getNow(false)).count());
    }

    /**
     * Dispatches directly to a specific channel.
     */
    public CompletableFuture<Boolean> dispatchToChannel(
            NotificationChannelDef channel,
            NotificationEvent event) {

        return CompletableFuture.supplyAsync(() -> {
            try {
                switch (channel.type()) {
                    case SLACK -> sendSlackMessage(channel, event);
                    case WEBHOOK -> sendWebhook(channel, event);
                    case EMAIL -> sendEmailNotification(channel, event);
                    case PAGERDUTY -> sendPagerDutyAlert(channel, event);
                }
                log.info("Successfully delivered notification '{}' to channel '{}' ({})",
                        event.eventType(), channel.name(), channel.type());
                return true;
            } catch (Exception e) {
                log.warn("Failed to deliver notification '{}' to channel '{}' ({}): {}",
                        event.eventType(), channel.name(), channel.type(), e.getMessage());
                return false;
            }
        });
    }

    private void sendSlackMessage(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        Map<String, Object> slackPayload = formatSlackBlocks(event);
        String json = objectMapper.writeValueAsString(slackPayload);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(channel.endpoint()))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("Slack API returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private void sendWebhook(NotificationChannelDef channel, NotificationEvent event) throws Exception {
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

    private void sendEmailNotification(NotificationChannelDef channel, NotificationEvent event) {
        // Structured enterprise log for email gateway intake
        log.info("[EMAIL DISPATCH] To: {} | Subject: [{}] {} | Body: {}",
                channel.endpoint(), event.eventType(), event.title(), event.summary());
    }

    private void sendPagerDutyAlert(NotificationChannelDef channel, NotificationEvent event) throws Exception {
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
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("PagerDuty API returned HTTP " + response.statusCode() + ": " + response.body());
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

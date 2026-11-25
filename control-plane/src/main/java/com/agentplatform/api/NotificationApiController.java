package com.agentplatform.api;

import com.agentplatform.notification.EnterpriseNotificationService;
import com.agentplatform.notification.NotificationChannelDef;
import com.agentplatform.notification.NotificationEvent;
import com.agentplatform.notification.NotificationRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * REST API for Enterprise Config-Driven Notification Channels.
 * Enables teams to register Slack, Email, Webhook, and PagerDuty notifiers,
 * configure default team/platform channels, and test delivery.
 */
@RestController
@RequestMapping("/v1/notifications")
public class NotificationApiController {

    private final NotificationRegistry registry;
    private final EnterpriseNotificationService notificationService;

    public NotificationApiController(
            NotificationRegistry registry,
            EnterpriseNotificationService notificationService) {
        this.registry = registry;
        this.notificationService = notificationService;
    }

    public record ChannelRegistrationRequest(
            String name,
            NotificationChannelDef.ChannelType type,
            String endpoint,
            @Nullable String ownerGroup,
            boolean isDefault,
            @Nullable List<String> subscribedEvents,
            @Nullable Map<String, String> headers,
            boolean enabled
    ) {}

    /**
     * Registers or updates a notification channel for a tenant.
     */
    @PostMapping("/channels")
    public ResponseEntity<NotificationChannelDef> registerChannel(
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId,
            @RequestBody ChannelRegistrationRequest req) {

        String id = "chan_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        NotificationChannelDef channel = new NotificationChannelDef(
                id,
                req.name(),
                tenantId,
                req.type(),
                req.endpoint(),
                req.ownerGroup(),
                req.isDefault(),
                req.subscribedEvents() != null ? req.subscribedEvents() : List.of(),
                req.headers() != null ? req.headers() : Map.of(),
                req.enabled(),
                Instant.now()
        );

        NotificationChannelDef saved = registry.registerChannel(channel);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    /**
     * Lists all registered channels for a tenant.
     */
    @GetMapping("/channels")
    public ResponseEntity<List<NotificationChannelDef>> listChannels(
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        return ResponseEntity.ok(registry.listChannels(tenantId));
    }

    /**
     * Retrieves channel by name.
     */
    @GetMapping("/channels/{name}")
    public ResponseEntity<?> getChannel(
            @PathVariable("name") String name,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        return registry.getChannel(tenantId, name)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }

    /**
     * Deletes a channel by name.
     */
    @DeleteMapping("/channels/{name}")
    public ResponseEntity<?> deleteChannel(
            @PathVariable("name") String name,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        boolean removed = registry.deleteChannel(tenantId, name);
        if (removed) {
            return ResponseEntity.ok(Map.of("status", "DELETED", "name", name));
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
    }

    /**
     * Dispatches a test event to verify channel connectivity.
     */
    @PostMapping("/channels/{name}/test")
    public ResponseEntity<?> testChannel(
            @PathVariable("name") String name,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {

        Optional<NotificationChannelDef> channelOpt = registry.getChannel(tenantId, name);
        if (channelOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "CHANNEL_NOT_FOUND"));
        }

        NotificationChannelDef channel = channelOpt.get();
        NotificationEvent testEvent = new NotificationEvent(
                "evt_test_" + System.currentTimeMillis(),
                tenantId,
                "TEST_EVENT",
                "test-agent",
                "main",
                "1.0.0",
                "🔔 Connectivity Test: " + channel.name(),
                "This is a test notification dispatched from the Agent Platform to verify endpoint connectivity.",
                "tester",
                channel.ownerGroup(),
                null,
                Map.of("test", true, "channelType", channel.type().name()),
                Instant.now()
        );

        notificationService.dispatchToChannel(channel, testEvent);
        return ResponseEntity.ok(Map.of(
                "status", "DISPATCHED",
                "channelName", channel.name(),
                "type", channel.type().name(),
                "endpoint", channel.endpoint()
        ));
    }
}

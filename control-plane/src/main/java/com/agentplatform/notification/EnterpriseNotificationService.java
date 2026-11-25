package com.agentplatform.notification;

import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enterprise Asynchronous Notification Dispatcher.
 * Coordinates multi-channel notifications across pluggable {@link NotificationChannelProvider}
 * implementations (Slack, Microsoft Teams, Email, Generic Webhooks, PagerDuty, etc.)
 * without blocking core platform execution.
 */
@Service
public class EnterpriseNotificationService {

    private static final Logger log = LoggerFactory.getLogger(EnterpriseNotificationService.class);

    private final NotificationRegistry registry;
    private final Map<NotificationChannelDef.ChannelType, NotificationChannelProvider> providers = new ConcurrentHashMap<>();

    /**
     * Spring-managed constructor auto-discovering all registered {@link NotificationChannelProvider} beans.
     */
    public EnterpriseNotificationService(
            NotificationRegistry registry,
            List<NotificationChannelProvider> providerList) {
        this.registry = registry;
        for (NotificationChannelProvider provider : providerList) {
            registerProvider(provider);
        }
    }

    /**
     * Standalone/Test constructor automatically initializing standard enterprise providers.
     */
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
        registerProvider(new SlackNotificationProvider(objectMapper, httpClient));
        registerProvider(new TeamsNotificationProvider(objectMapper, httpClient));
        registerProvider(new EmailNotificationProvider(objectMapper, httpClient));
        registerProvider(new WebhookNotificationProvider(objectMapper, httpClient));
        registerProvider(new PagerDutyNotificationProvider(objectMapper, httpClient));
    }

    /**
     * Registers or overrides a channel provider dynamically.
     */
    public void registerProvider(NotificationChannelProvider provider) {
        providers.put(provider.channelType(), provider);
        log.info("Registered notification provider for channel type '{}': {}",
                provider.channelType(), provider.getClass().getSimpleName());
    }

    /**
     * Returns true if an implementor provider is active for the given channel type.
     */
    public boolean hasProvider(NotificationChannelDef.ChannelType type) {
        return providers.containsKey(type);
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
     * Dispatches directly to a specific channel via its registered provider.
     */
    public CompletableFuture<Boolean> dispatchToChannel(
            NotificationChannelDef channel,
            NotificationEvent event) {

        return CompletableFuture.supplyAsync(() -> {
            try {
                NotificationChannelProvider provider = providers.get(channel.type());
                if (provider == null) {
                    throw new UnsupportedOperationException(
                            "No NotificationChannelProvider registered for channel type '" + channel.type()
                            + "' on channel '" + channel.name() + "'");
                }

                provider.dispatch(channel, event);
                log.info("Successfully delivered notification '{}' to channel '{}' (type: {}) via {}",
                        event.eventType(), channel.name(), channel.type(), provider.getClass().getSimpleName());
                return true;
            } catch (Exception e) {
                log.warn("Failed to deliver notification '{}' to channel '{}' (type: {}): {}",
                        event.eventType(), channel.name(), channel.type(), e.getMessage());
                return false;
            }
        });
    }
}

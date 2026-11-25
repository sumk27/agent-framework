package com.agentplatform.notification;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enterprise Registry for Config-Driven Notification Channels.
 * Provides hierarchical channel resolution:
 * Agent-Declared Channels -> Team Default Channel -> Platform Fallback Channel.
 */
@Service
public class NotificationRegistry {

    private static final Logger log = LoggerFactory.getLogger(NotificationRegistry.class);

    private final @Nullable ClusterConfigStore configStore;
    private final ObjectMapper objectMapper;
    private final Map<String, Map<String, NotificationChannelDef>> inMemoryChannels = new ConcurrentHashMap<>();

    public NotificationRegistry(@Nullable ClusterConfigStore configStore) {
        this(configStore, defaultMapper());
    }

    public NotificationRegistry(@Nullable ClusterConfigStore configStore, ObjectMapper objectMapper) {
        this.configStore = configStore;
        this.objectMapper = objectMapper;
    }

    private static ObjectMapper defaultMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        return mapper;
    }

    /**
     * Registers or updates a notification channel.
     */
    public NotificationChannelDef registerChannel(NotificationChannelDef channel) {
        cacheChannel(channel);
        if (configStore != null) {
            String key = storageKey(channel.tenantId(), channel.name());
            try {
                String json = objectMapper.writeValueAsString(channel);
                configStore.set(key, json);
            } catch (Exception e) {
                log.warn("Failed to write notification channel to ClusterConfigStore at '{}': {}", key, e.getMessage());
            }
        }
        log.info("Registered notification channel '{}' (type: {}, team: {}, default: {})",
                channel.name(), channel.type(), channel.ownerGroup(), channel.isDefault());
        return channel;
    }

    /**
     * Retrieves a notification channel by tenant and name.
     */
    public Optional<NotificationChannelDef> getChannel(String tenantId, String name) {
        if (configStore != null) {
            String key = storageKey(tenantId, name);
            Optional<String> valOpt = configStore.get(key);
            if (valOpt.isPresent()) {
                try {
                    NotificationChannelDef ch = objectMapper.readValue(valOpt.get(), NotificationChannelDef.class);
                    cacheChannel(ch);
                    return Optional.of(ch);
                } catch (Exception e) {
                    log.warn("Failed to parse notification channel from ClusterConfigStore at '{}': {}", key, e.getMessage());
                }
            }
        }

        Map<String, NotificationChannelDef> tenantMap = inMemoryChannels.get(tenantId);
        if (tenantMap != null) {
            return Optional.ofNullable(tenantMap.get(name));
        }
        return Optional.empty();
    }

    /**
     * Lists all registered notification channels for a tenant.
     */
    public List<NotificationChannelDef> listChannels(String tenantId) {
        Map<String, NotificationChannelDef> combined = new HashMap<>();

        Map<String, NotificationChannelDef> local = inMemoryChannels.get(tenantId);
        if (local != null) {
            combined.putAll(local);
        }

        if (configStore != null) {
            String prefix = "notification_channel:" + tenantId + ":";
            Map<String, String> stored = configStore.getPrefix(prefix);
            for (String json : stored.values()) {
                try {
                    NotificationChannelDef ch = objectMapper.readValue(json, NotificationChannelDef.class);
                    combined.put(ch.name(), ch);
                } catch (Exception e) {
                    log.warn("Failed to parse notification channel json: {}", e.getMessage());
                }
            }
        }

        List<NotificationChannelDef> list = new ArrayList<>(combined.values());
        list.sort(Comparator.comparing(NotificationChannelDef::name));
        return list;
    }

    /**
     * Deletes a notification channel.
     */
    public boolean deleteChannel(String tenantId, String name) {
        Map<String, NotificationChannelDef> local = inMemoryChannels.get(tenantId);
        boolean removed = local != null && local.remove(name) != null;
        if (configStore != null) {
            configStore.delete(storageKey(tenantId, name));
            removed = true;
        }
        return removed;
    }

    /**
     * Resolves target notification channels for an agent spec and event type using the
     * enterprise fallback hierarchy:
     * 1. Agent Spec explicit channels (`spec.notifications.channels`)
     * 2. Team Default channel for `spec.rbac.ownerGroup`
     * 3. Platform-wide Default channel
     */
    public List<NotificationChannelDef> resolveChannelsForAgent(
            String tenantId,
            AgentSpec spec,
            String eventType) {

        List<NotificationChannelDef> resolved = new ArrayList<>();
        List<NotificationChannelDef> allTenantChannels = listChannels(tenantId);

        // Tier 1: Agent Spec explicitly declared channels
        if (spec.notifications() != null && !spec.notifications().channels().isEmpty()) {
            for (String channelName : spec.notifications().channels()) {
                Optional<NotificationChannelDef> chOpt = allTenantChannels.stream()
                        .filter(c -> c.name().equalsIgnoreCase(channelName))
                        .findFirst();
                if (chOpt.isPresent()) {
                    NotificationChannelDef ch = chOpt.get();
                    if (ch.enabled() && ch.matchesEvent(eventType)) {
                        resolved.add(ch);
                    }
                } else {
                    log.warn("Agent '{}' declared notification channel '{}' which is not registered in tenant '{}'",
                            spec.metadata().name(), channelName, tenantId);
                }
            }
            if (!resolved.isEmpty()) {
                return resolved;
            }
        }

        // Tier 2: Team Default Channel (spec.rbac.ownerGroup)
        String ownerGroup = spec.rbac() != null ? spec.rbac().ownerGroup() : null;
        if (ownerGroup != null && !ownerGroup.isBlank()) {
            Optional<NotificationChannelDef> teamDefault = allTenantChannels.stream()
                    .filter(c -> c.enabled() && c.isDefault() && ownerGroup.equalsIgnoreCase(c.ownerGroup()) && c.matchesEvent(eventType))
                    .findFirst();
            teamDefault.ifPresent(resolved::add);
            if (!resolved.isEmpty()) {
                return resolved;
            }
        }

        // Tier 3: Platform Fallback Default Channel (ownerGroup is null or "platform-admin")
        Optional<NotificationChannelDef> platformDefault = allTenantChannels.stream()
                .filter(c -> c.enabled() && c.isDefault() && (c.ownerGroup() == null || "platform-admin".equalsIgnoreCase(c.ownerGroup())) && c.matchesEvent(eventType))
                .findFirst();
        platformDefault.ifPresent(resolved::add);

        return resolved;
    }

    private void cacheChannel(NotificationChannelDef ch) {
        inMemoryChannels.computeIfAbsent(ch.tenantId(), k -> new ConcurrentHashMap<>())
                .put(ch.name(), ch);
    }

    private String storageKey(String tenantId, String name) {
        return "notification_channel:" + tenantId + ":" + name;
    }
}

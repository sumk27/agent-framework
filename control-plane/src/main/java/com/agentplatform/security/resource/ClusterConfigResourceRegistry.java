package com.agentplatform.security.resource;

import com.agentplatform.cluster.ClusterConfigStore;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Distributed cluster-backed implementation of {@link ResourceRegistry}.
 * Backed by {@link ClusterConfigStore} (DynamoDB / Redis / In-Memory)
 * with a high-performance local read-through cache for sub-millisecond RBAC evaluations.
 */
public class ClusterConfigResourceRegistry implements ResourceRegistry {

    private static final String KEY_PREFIX = "RESOURCE#";

    private final ClusterConfigStore store;
    private final ObjectMapper mapper;
    private final Map<String, ResourceObject> localCache = new ConcurrentHashMap<>();

    public ClusterConfigResourceRegistry(ClusterConfigStore store) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @Override
    public void register(ResourceObject object) {
        Objects.requireNonNull(object, "object must not be null");
        String key = buildKey(object.arn());
        try {
            String json = mapper.writeValueAsString(object);
            store.set(key, json);
            localCache.put(object.arn().toArnString(), object);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize resource object: " + object.arn(), e);
        }
    }

    @Override
    public Optional<ResourceObject> get(ResourceArn arn) {
        Objects.requireNonNull(arn, "arn must not be null");
        String arnStr = arn.toArnString();
        ResourceObject cached = localCache.get(arnStr);
        if (cached != null) {
            return Optional.of(cached);
        }

        String key = buildKey(arn);
        Optional<String> jsonOpt = store.get(key);
        if (jsonOpt.isEmpty()) {
            return Optional.empty();
        }

        try {
            ResourceObject obj = mapper.readValue(jsonOpt.get(), ResourceObject.class);
            localCache.put(arnStr, obj);
            return Optional.of(obj);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize resource: " + arnStr, e);
        }
    }

    @Override
    public List<ResourceObject> listByTenant(String tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        String prefix = KEY_PREFIX + tenantId + "#";
        Map<String, String> entries = store.getPrefix(prefix);
        List<ResourceObject> list = new ArrayList<>();
        for (String json : entries.values()) {
            try {
                ResourceObject obj = mapper.readValue(json, ResourceObject.class);
                list.add(obj);
                localCache.put(obj.arn().toArnString(), obj);
            } catch (Exception ignored) {}
        }
        return List.copyOf(list);
    }

    @Override
    public List<ResourceObject> listByType(String tenantId, ResourceType type) {
        return listByTenant(tenantId).stream()
            .filter(r -> r.type() == type)
            .toList();
    }

    @Override
    public List<ResourceObject> listByParent(ResourceArn parentArn) {
        Objects.requireNonNull(parentArn, "parentArn must not be null");
        return listByTenant(parentArn.tenantId()).stream()
            .filter(r -> parentArn.equals(r.parentArn()) || parentArn.equals(r.arn().parentArn()))
            .toList();
    }

    @Override
    public void updateAcl(ResourceArn arn, ResourceAcl newAcl) {
        Objects.requireNonNull(arn, "arn must not be null");
        Objects.requireNonNull(newAcl, "newAcl must not be null");
        Optional<ResourceObject> existingOpt = get(arn);
        if (existingOpt.isEmpty()) {
            throw new NoSuchElementException("Resource not found: " + arn);
        }
        ResourceObject existing = existingOpt.get();
        ResourceObject updated = new ResourceObject(
            existing.arn(),
            existing.type(),
            existing.name(),
            existing.parentArn(),
            newAcl,
            existing.spec(),
            existing.tags(),
            existing.createdAt(),
            Instant.now()
        );
        register(updated);
    }

    @Override
    public void delete(ResourceArn arn) {
        Objects.requireNonNull(arn, "arn must not be null");
        String key = buildKey(arn);
        store.delete(key);
        localCache.remove(arn.toArnString());
    }

    private String buildKey(ResourceArn arn) {
        return KEY_PREFIX + arn.tenantId() + "#" + arn.toArnString();
    }
}

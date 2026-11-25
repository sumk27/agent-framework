package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Generic Shared and Private Memory Configuration for Agents.
 * Supports private agent state, cross-agent shared blackboards,
 * RBAC group-based permissions, and pluggable storage durability.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MemoryConfig(
    @JsonProperty("enabled")
    boolean enabled,

    @JsonProperty("sharedKey")
    @Nullable
    String sharedKey,

    @JsonProperty("ownerGroup")
    @Nullable
    String ownerGroup,

    @JsonProperty("allowedGroups")
    List<String> allowedGroups,

    @JsonProperty("writeAccess")
    String writeAccess,

    @JsonProperty("claims")
    List<MemoryClaimDef> claims,

    @JsonProperty("storage")
    MemoryStorageConfig storage,

    @JsonProperty("publicFields")
    List<String> publicFields
) {
    public MemoryConfig {
        allowedGroups = allowedGroups == null ? List.of() : List.copyOf(allowedGroups);
        claims = claims == null ? List.of() : List.copyOf(claims);
        publicFields = publicFields == null ? List.of() : List.copyOf(publicFields);
        writeAccess = (writeAccess == null || writeAccess.isBlank()) ? "owner_only" : writeAccess.toLowerCase();
        storage = storage == null ? MemoryStorageConfig.defaultFast() : storage;
    }

    public static MemoryConfig disabled() {
        return new MemoryConfig(false, null, null, List.of(), "owner_only", List.of(), MemoryStorageConfig.defaultFast(), List.of());
    }

    public static MemoryConfig privateFast() {
        return new MemoryConfig(true, null, null, List.of(), "owner_only", List.of(), MemoryStorageConfig.defaultFast(), List.of());
    }

    public static MemoryConfig shared(String key, String ownerGroup, List<String> allowedGroups, boolean durable) {
        MemoryStorageConfig storage = durable ? MemoryStorageConfig.defaultDurable() : MemoryStorageConfig.defaultFast();
        return new MemoryConfig(true, key, ownerGroup, allowedGroups, "owner_only", List.of(), storage, List.of());
    }

    @JsonIgnore
    public boolean isShared() {
        return sharedKey != null && !sharedKey.isBlank();
    }
}

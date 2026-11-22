package com.agentplatform.security.resource;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Universal resource object in the platform governance hierarchy.
 * Every managed entity (Agent, Step, Run, MCP Def/Instance/Tool, Vector DB/Coll)
 * is represented as a ResourceObject.
 */
public record ResourceObject(
    ResourceArn arn,
    ResourceType type,
    String name,
    @Nullable ResourceArn parentArn,
    ResourceAcl acl,
    Map<String, Object> spec,
    Map<String, String> tags,
    Instant createdAt,
    Instant updatedAt
) {
    public ResourceObject {
        Objects.requireNonNull(arn, "arn must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(acl, "acl must not be null");
        spec = spec != null ? Map.copyOf(spec) : Map.of();
        tags = tags != null ? Map.copyOf(tags) : Map.of();
        createdAt = createdAt != null ? createdAt : Instant.now();
        updatedAt = updatedAt != null ? updatedAt : Instant.now();
    }

    public static ResourceObject create(
        ResourceArn arn,
        ResourceType type,
        String name,
        @Nullable ResourceArn parentArn,
        ResourceAcl acl,
        Map<String, Object> spec,
        Map<String, String> tags
    ) {
        Instant now = Instant.now();
        return new ResourceObject(arn, type, name, parentArn, acl, spec, tags, now, now);
    }
}

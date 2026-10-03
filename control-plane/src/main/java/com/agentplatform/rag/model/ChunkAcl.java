package com.agentplatform.rag.model;

import org.jspecify.annotations.Nullable;
import java.util.List;

/**
 * Access Control List (ACL) attached to each document chunk.
 * Used for zero-trust pre-filtering in Vector DB and Elasticsearch.
 */
public record ChunkAcl(
    @Nullable String ownerGroup,
    List<String> allowedGroups,
    List<String> allowedRoles,
    List<String> allowedUsers,
    ClassificationLevel classificationLevel
) {
    public enum ClassificationLevel {
        PUBLIC,
        INTERNAL,
        CONFIDENTIAL,
        RESTRICTED
    }

    public static ChunkAcl publicAccess() {
        return new ChunkAcl(null, List.of(), List.of(), List.of(), ClassificationLevel.PUBLIC);
    }

    public static ChunkAcl internalAccess(String ownerGroup, List<String> allowedGroups) {
        return new ChunkAcl(ownerGroup, allowedGroups, List.of(), List.of(), ClassificationLevel.INTERNAL);
    }

    public static ChunkAcl confidentialAccess(String ownerGroup, List<String> allowedGroups, List<String> allowedRoles) {
        return new ChunkAcl(ownerGroup, allowedGroups, allowedRoles, List.of(), ClassificationLevel.CONFIDENTIAL);
    }
}

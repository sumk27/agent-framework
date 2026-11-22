package com.agentplatform.messaging;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;

/**
 * Immutable snapshot record of an Agent specification when pushed or promoted to production.
 * Published to Kafka/S3 and ingested into ClickHouse with RBAC metadata to enable audit queries
 * restricted to authorized user groups.
 */
public record AgentSnapshotRecord(
    String snapshotId,
    String tenantId,
    String agentName,
    String version,
    @Nullable String baseVersion,
    String commitSha,
    String promotedBy,
    Instant timestamp,
    String yamlSpec,
    String ownerGroup,
    List<String> allowedGroups,
    String classification
) {
    public AgentSnapshotRecord {
        allowedGroups = allowedGroups == null ? List.of() : List.copyOf(allowedGroups);
        classification = classification == null ? "INTERNAL" : classification;
    }

    public String resourceArn() {
        return "arn:agentplatform:" + tenantId + ":agent:def/prod/" + agentName + ":" + version;
    }
}


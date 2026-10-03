package com.agentplatform.security.store;

import java.time.Instant;
import java.util.Set;

/**
 * Immutable RBAC Policy Record defining permissions and roles
 * assigned to a User or Group within a Tenant.
 */
public record RBACPolicyRecord(
    String tenantId,
    String subjectType, // "USER", "GROUP"
    String subjectId,
    Set<String> roles,
    Set<String> permissions,
    Instant createdAt
) {
    public RBACPolicyRecord {
        roles = Set.copyOf(roles);
        permissions = Set.copyOf(permissions);
    }
}

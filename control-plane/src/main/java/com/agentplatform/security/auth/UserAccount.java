package com.agentplatform.security.auth;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;

/**
 * Immutable platform user account representation stored in the system of record.
 */
public record UserAccount(
    String userId,
    String tenantId,
    String email,
    String name,
    @Nullable String avatarUrl,
    String provider,
    List<String> groups,
    boolean isSystemAdmin,
    String status, // "ACTIVE", "SUSPENDED"
    Instant createdAt,
    Instant lastLoginAt
) {
    public UserAccount {
        groups = groups != null ? List.copyOf(groups) : List.of();
        status = status != null ? status : "ACTIVE";
    }

    public boolean isActive() {
        return "ACTIVE".equalsIgnoreCase(status);
    }
}

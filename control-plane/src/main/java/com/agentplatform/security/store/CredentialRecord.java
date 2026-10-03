package com.agentplatform.security.store;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;

/**
 * Immutable Credential Record representing an access token, API key,
 * or OAuth credential scoped to Global, Org, Group, or User.
 */
public record CredentialRecord(
    String tenantId,
    String scopeType, // "GLOBAL", "ORG", "GROUP", "USER"
    String scopeId,
    String serviceName,
    String secretValue,
    String tokenType, // "BEARER", "API_KEY", "BASIC"
    @Nullable Instant expiresAt,
    Map<String, String> metadata
) {
    public CredentialRecord {
        metadata = Map.copyOf(metadata);
    }
}

package com.agentplatform.security.auth;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Normalized user profile payload resolved from an external Identity Provider (Google, Okta, OIDC).
 */
public record UserProfile(
    String subjectId,
    String email,
    String name,
    @Nullable String avatarUrl,
    String provider,
    @Nullable String hostedDomain,
    Map<String, Object> rawClaims
) {
    public UserProfile {
        rawClaims = rawClaims != null ? Map.copyOf(rawClaims) : Map.of();
    }
}

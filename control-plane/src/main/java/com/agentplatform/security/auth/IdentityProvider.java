package com.agentplatform.security.auth;

import org.jspecify.annotations.Nullable;

/**
 * Universal Identity Provider (IdP) contract.
 * Enables pluggable authentication (Google, Okta, GitHub, Keycloak, generic OIDC).
 */
public interface IdentityProvider {

    /**
     * Unique identifier for this provider (e.g., "google", "okta", "github").
     */
    String providerId();

    /**
     * Human-readable display label (e.g., "Google Workspace", "Okta SSO").
     */
    String displayName();

    /**
     * Whether this provider has required credentials configured.
     */
    boolean isConfigured();

    /**
     * Generates the OAuth / OIDC authorization consent redirect URL.
     */
    String getAuthorizationUrl(String state, @Nullable String redirectUri);

    /**
     * Verifies an incoming authorization code or OIDC ID Token credential,
     * returning a normalized UserProfile.
     *
     * @param credentialOrCode Google ID Token (JWT) or OAuth authorization code.
     * @param redirectUri Original OAuth redirect URI matching authorization request.
     * @return Normalized UserProfile.
     * @throws IllegalArgumentException If token is invalid, expired, or domain is forbidden.
     */
    UserProfile verifyCredential(String credentialOrCode, @Nullable String redirectUri);
}

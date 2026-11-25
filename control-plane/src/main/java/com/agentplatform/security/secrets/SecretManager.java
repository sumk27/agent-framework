package com.agentplatform.security.secrets;

import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.SecurityCredentialStore;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central Enterprise Secret Manager.
 * Orchestrates multi-vault secret resolution, TTL caching, audit logging,
 * and zero-trust credential injection.
 */
@Service
public class SecretManager {

    private static final Logger log = LoggerFactory.getLogger(SecretManager.class);

    private record CachedSecret(String value, Instant expiresAt) {}

    private final Map<String, SecretProvider> providers = new ConcurrentHashMap<>();
    private final Map<String, CachedSecret> cache = new ConcurrentHashMap<>();
    private final @Nullable SecurityCredentialStore credentialStore;
    private final Duration defaultTtl;

    public SecretManager() {
        this(List.of(new EnvSecretProvider()), null, Duration.ofMinutes(5));
    }

    public SecretManager(List<SecretProvider> providerList) {
        this(providerList, null, Duration.ofMinutes(5));
    }

    @Autowired
    public SecretManager(
            List<SecretProvider> providerList,
            @Nullable SecurityCredentialStore credentialStore) {
        this(providerList, credentialStore, Duration.ofMinutes(5));
    }

    public SecretManager(
            List<SecretProvider> providerList,
            @Nullable SecurityCredentialStore credentialStore,
            Duration defaultTtl) {
        this.credentialStore = credentialStore;
        this.defaultTtl = defaultTtl;
        for (SecretProvider provider : providerList) {
            registerProvider(provider);
        }
    }

    /**
     * Registers a secret provider dynamically.
     */
    public void registerProvider(SecretProvider provider) {
        providers.put(provider.protocol().toLowerCase(Locale.ROOT), provider);
        log.info("Registered secret provider for protocol '{}': {}",
                provider.protocol(), provider.getClass().getSimpleName());
    }

    /**
     * Resolves a secret reference string.
     *
     * @param tenantId The tenant context
     * @param secretRef Raw reference (e.g. "vault://secret/stripe#key", "aws-sm://db#pwd", "OPENAI_API_KEY")
     * @return Optional containing plaintext secret
     */
    public Optional<String> resolveSecret(String tenantId, @Nullable String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return Optional.empty();
        }

        String cacheKey = tenantId + ":" + secretRef.trim();

        // 1. Check in-memory cache
        CachedSecret cached = cache.get(cacheKey);
        if (cached != null) {
            if (Instant.now().isBefore(cached.expiresAt())) {
                return Optional.of(cached.value());
            }
            cache.remove(cacheKey);
        }

        SecretUri uri = SecretUri.parse(secretRef);
        Optional<String> resolved = Optional.empty();

        try {
            // 2. Delegate to matching provider if scheme is specified
            SecretProvider provider = providers.get(uri.scheme());
            if (provider != null) {
                resolved = provider.resolveSecret(tenantId, uri);
            } else if ("ref".equals(uri.scheme())) {
                // Bare reference fallback order:
                // a. Check internal SecurityCredentialStore
                if (credentialStore != null) {
                    resolved = credentialStore.getCredential(tenantId, "GLOBAL", "default", uri.path())
                            .or(() -> credentialStore.getCredential(tenantId, "ORG", "default", uri.path()))
                            .map(CredentialRecord::secretValue);
                }

                // b. Check environment variable fallback
                if (resolved.isEmpty()) {
                    SecretProvider envProvider = providers.get("env");
                    if (envProvider != null) {
                        resolved = envProvider.resolveSecret(tenantId, new SecretUri("env", uri.path(), null, "env://" + uri.path()));
                    }
                }
            } else {
                log.warn("No secret provider registered for URI scheme '{}' in reference '{}'", uri.scheme(), secretRef);
            }
        } catch (Exception e) {
            log.error("Failed to resolve secret for ref '{}' (tenant: {}): {}", secretRef, tenantId, e.getMessage());
            return Optional.empty();
        }

        if (resolved.isPresent()) {
            cache.put(cacheKey, new CachedSecret(resolved.get(), Instant.now().plus(defaultTtl)));
            log.info("[SECRET AUDIT] Tenant: {} | Protocol: {} | Path: {} | Status: RESOLVED",
                    tenantId, uri.scheme(), uri.path());
            return resolved;
        }

        log.debug("[SECRET AUDIT] Tenant: {} | Protocol: {} | Path: {} | Status: NOT_FOUND",
                tenantId, uri.scheme(), uri.path());
        return Optional.empty();
    }

    /**
     * Evicts a secret from cache.
     */
    public void invalidate(String tenantId, String secretRef) {
        cache.remove(tenantId + ":" + secretRef.trim());
    }

    /**
     * Clears entire secret cache.
     */
    public void clearCache() {
        cache.clear();
    }
}

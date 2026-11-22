package com.agentplatform.security.auth;

import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central registry for all pluggable identity providers across the control plane.
 */
public class IdentityProviderRegistry {

    private final Map<String, IdentityProvider> providers = new ConcurrentHashMap<>();

    public IdentityProviderRegistry(@Nullable List<IdentityProvider> initialProviders) {
        if (initialProviders != null) {
            for (IdentityProvider p : initialProviders) {
                registerProvider(p);
            }
        }
    }

    public IdentityProviderRegistry() {
        this(List.of());
    }

    public void registerProvider(IdentityProvider provider) {
        providers.put(provider.providerId().toLowerCase(Locale.ROOT), provider);
    }

    public Optional<IdentityProvider> getProvider(String providerId) {
        return Optional.ofNullable(providers.get(providerId.toLowerCase(Locale.ROOT)));
    }

    public List<ProviderInfo> listProviders() {
        return providers.values().stream()
            .map(p -> new ProviderInfo(
                p.providerId(),
                p.displayName(),
                p.isConfigured()
            ))
            .sorted(Comparator.comparing(ProviderInfo::providerId))
            .toList();
    }

    public record ProviderInfo(
        String providerId,
        String displayName,
        boolean configured
    ) {}
}

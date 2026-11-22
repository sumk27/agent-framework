package com.agentplatform.security.auth;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.*;

/**
 * Enterprise User Management and Just-In-Time (JIT) Provisioning Service.
 * Unifies identity provider authentication, automatic account provisioning, role/group mapping,
 * and user lifecycle status management across tenants.
 */
public class UserManagementService {

    public record AuthResult(
        String token,
        String tokenType,
        long expiresInSeconds,
        UserAccount user
    ) {}

    private final UserRepository userRepository;
    private final IdentityProviderRegistry providerRegistry;
    private final PlatformTokenService tokenService;
    private final List<String> globalAdminEmails;
    private final List<String> defaultGroups;

    public UserManagementService(
        UserRepository userRepository,
        IdentityProviderRegistry providerRegistry,
        PlatformTokenService tokenService,
        List<String> globalAdminEmails,
        List<String> defaultGroups
    ) {
        this.userRepository = userRepository;
        this.providerRegistry = providerRegistry;
        this.tokenService = tokenService;
        this.globalAdminEmails = globalAdminEmails != null ? List.copyOf(globalAdminEmails) : List.of();
        this.defaultGroups = defaultGroups != null && !defaultGroups.isEmpty() ? List.copyOf(defaultGroups) : List.of("operator");
    }

    public UserManagementService(
        UserRepository userRepository,
        IdentityProviderRegistry providerRegistry,
        PlatformTokenService tokenService
    ) {
        this(userRepository, providerRegistry, tokenService, List.of("admin@company.com"), List.of("operator"));
    }

    /**
     * Authenticates an incoming identity token or authorization code with the specified IdP,
     * JIT-provisions the user account if first login, updates last login telemetry, and issues a platform JWT.
     */
    public AuthResult authenticateAndProvision(
        String tenantId,
        String providerId,
        String credentialOrCode,
        @Nullable String redirectUri
    ) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default-tenant";

        IdentityProvider provider = providerRegistry.getProvider(providerId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown or unsupported identity provider: " + providerId));

        UserProfile profile = provider.verifyCredential(credentialOrCode, redirectUri);
        String normalizedEmail = profile.email().toLowerCase(Locale.ROOT);

        Optional<UserAccount> existingOpt = userRepository.findByEmail(resolvedTenant, normalizedEmail);
        UserAccount account;

        Instant now = Instant.now();
        if (existingOpt.isPresent()) {
            UserAccount existing = existingOpt.get();
            if (!existing.isActive()) {
                throw new SecurityException("User account [" + normalizedEmail + "] is suspended. Contact administrator.");
            }

            List<String> currentGroups = existing.groups();
            boolean currentIsAdmin = existing.isSystemAdmin();

            if (profile.rawClaims().containsKey("groups") && profile.rawClaims().get("groups") instanceof List<?> list) {
                List<String> claimGroups = new ArrayList<>();
                for (Object item : list) {
                    if (item != null) claimGroups.add(item.toString());
                }
                if (!claimGroups.isEmpty()) {
                    currentGroups = claimGroups;
                }
            }
            if (profile.rawClaims().containsKey("isSystemAdmin")) {
                currentIsAdmin = Boolean.TRUE.equals(profile.rawClaims().get("isSystemAdmin"));
            }

            account = new UserAccount(
                existing.userId(),
                existing.tenantId(),
                existing.email(),
                profile.name() != null && !profile.name().isBlank() ? profile.name() : existing.name(),
                profile.avatarUrl() != null ? profile.avatarUrl() : existing.avatarUrl(),
                existing.provider(),
                currentGroups,
                currentIsAdmin,
                existing.status(),
                existing.createdAt(),
                now
            );
            userRepository.saveUser(account);
        } else {
            // First time login: Just-In-Time (JIT) Account Provisioning
            boolean isSystemAdmin = false;
            List<String> assignedGroups = new ArrayList<>(defaultGroups);

            if (profile.rawClaims().containsKey("groups") && profile.rawClaims().get("groups") instanceof List<?> list) {
                assignedGroups.clear();
                for (Object item : list) {
                    if (item != null) assignedGroups.add(item.toString());
                }
            }

            if (profile.rawClaims().containsKey("isSystemAdmin")) {
                isSystemAdmin = Boolean.TRUE.equals(profile.rawClaims().get("isSystemAdmin"));
            }

            for (String adminEmail : globalAdminEmails) {
                if (adminEmail.equalsIgnoreCase(normalizedEmail)) {
                    isSystemAdmin = true;
                    if (!assignedGroups.contains("admins")) {
                        assignedGroups.add("admins");
                    }
                    if (!assignedGroups.contains("platform-admin")) {
                        assignedGroups.add("platform-admin");
                    }
                    break;
                }
            }

            account = new UserAccount(
                profile.subjectId(),
                resolvedTenant,
                normalizedEmail,
                profile.name(),
                profile.avatarUrl(),
                profile.provider(),
                assignedGroups,
                isSystemAdmin,
                "ACTIVE",
                now,
                now
            );
            userRepository.saveUser(account);
        }

        String platformToken = tokenService.generateToken(account);
        return new AuthResult(platformToken, "Bearer", tokenService.getExpirationSeconds(), account);
    }

    public List<UserAccount> listUsers(String tenantId) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default-tenant";
        return userRepository.listUsers(resolvedTenant);
    }

    public Optional<UserAccount> getUser(String tenantId, String userId) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default-tenant";
        return userRepository.findByUserId(resolvedTenant, userId);
    }

    public void updateUserGroups(String tenantId, String userId, List<String> groups) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default-tenant";
        userRepository.updateUserGroups(resolvedTenant, userId, groups);
    }

    public void updateUserStatus(String tenantId, String userId, String status) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default-tenant";
        userRepository.updateUserStatus(resolvedTenant, userId, status);
    }
}

package com.agentplatform.api;

import com.agentplatform.security.auth.IdentityProviderRegistry;
import com.agentplatform.security.auth.PlatformTokenService;
import com.agentplatform.security.auth.UserAccount;
import com.agentplatform.security.auth.UserManagementService;
import com.agentplatform.security.auth.UserManagementService.AuthResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Universal Authentication & Enterprise User Management Controller.
 * Handles OAuth 2.0 / OIDC provider discovery, Google login verification,
 * JIT account provisioning, JWT token issuance, and tenant user administration.
 */
@RestController
@RequestMapping("/v1")
public class AuthController {

    public record TokenExchangeRequest(
        @Nullable String credential,
        @Nullable String username,
        @Nullable String password,
        @Nullable String redirectUri,
        @Nullable String tenantId
    ) {
        public TokenExchangeRequest(String credential, @Nullable String redirectUri, @Nullable String tenantId) {
            this(credential, null, null, redirectUri, tenantId);
        }

        public String resolveCredential() {
            if (credential != null && !credential.isBlank()) {
                return credential;
            }
            if (username != null && password != null) {
                return username + ":" + password;
            }
            return "";
        }
    }

    public record UpdateGroupsRequest(
        List<String> groups
    ) {}

    public record UpdateStatusRequest(
        String status
    ) {}

    private final UserManagementService userManagementService;
    private final IdentityProviderRegistry providerRegistry;
    private final PlatformTokenService tokenService;

    @org.springframework.beans.factory.annotation.Autowired
    public AuthController(
        UserManagementService userManagementService,
        IdentityProviderRegistry providerRegistry,
        PlatformTokenService tokenService
    ) {
        this.userManagementService = userManagementService;
        this.providerRegistry = providerRegistry;
        this.tokenService = tokenService;
    }

    /**
     * Lists all configured and available identity providers (e.g. Google, Okta, GitHub).
     */
    @GetMapping("/auth/providers")
    public ResponseEntity<List<IdentityProviderRegistry.ProviderInfo>> getProviders() {
        return ResponseEntity.ok(providerRegistry.listProviders());
    }

    /**
     * Generates the OAuth authorization consent URL for a specific provider.
     */
    @GetMapping("/auth/providers/{provider}/url")
    public ResponseEntity<?> getAuthorizationUrl(
        @PathVariable("provider") String providerId,
        @RequestParam(value = "redirectUri", required = false) @Nullable String redirectUri,
        @RequestParam(value = "state", required = false) @Nullable String state
    ) {
        var providerOpt = providerRegistry.getProvider(providerId);
        if (providerOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "error", "PROVIDER_NOT_FOUND",
                "message", "Identity provider '" + providerId + "' is not registered"
            ));
        }

        String effectiveState = state != null ? state : UUID.randomUUID().toString();
        String url = providerOpt.get().getAuthorizationUrl(effectiveState, redirectUri);
        return ResponseEntity.ok(Map.of(
            "providerId", providerId,
            "authorizationUrl", url,
            "state", effectiveState
        ));
    }

    /**
     * Authenticates with an Identity Provider using an ID token or authorization code,
     * JIT-provisions the user account, and issues a platform JWT token.
     */
    @PostMapping("/auth/token/{provider}")
    public ResponseEntity<?> authenticateWithProvider(
        @PathVariable("provider") String providerId,
        @RequestBody TokenExchangeRequest request
    ) {
        try {
            AuthResult result = userManagementService.authenticateAndProvision(
                request.tenantId() != null ? request.tenantId() : "default-tenant",
                providerId,
                request.resolveCredential(),
                request.redirectUri()
            );
            return ResponseEntity.ok(result);
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                "error", "ACCOUNT_SUSPENDED",
                "message", e.getMessage() != null ? e.getMessage() : "Account is suspended"
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "AUTHENTICATION_FAILED",
                "message", e.getMessage() != null ? e.getMessage() : "Authentication failed"
            ));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                "error", "AUTH_SERVER_ERROR",
                "message", e.getMessage() != null ? e.getMessage() : "Internal authentication error"
            ));
        }
    }

    /**
     * Retrieves the profile, groups, and permissions of the currently authenticated caller.
     */
    @GetMapping("/auth/me")
    public ResponseEntity<?> getCurrentUser(
        @RequestHeader(value = "Authorization", required = false) @Nullable String authHeader,
        @RequestHeader(value = "X-User-ID", required = false) @Nullable String xUserId,
        @RequestHeader(value = "X-Tenant-ID", required = false) @Nullable String xTenantId
    ) {
        String tenantId = (xTenantId != null && !xTenantId.isBlank()) ? xTenantId : "default-tenant";

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            try {
                UserPrincipal principal = tokenService.verifyToken(token);
                Optional<UserAccount> userOpt = userManagementService.getUser(principal.tenantId(), principal.userId());
                if (userOpt.isPresent()) {
                    return ResponseEntity.ok(userOpt.get());
                }
                // Fallback: construct account from JWT claims directly
                return ResponseEntity.ok(new UserAccount(
                    principal.userId(),
                    principal.tenantId(),
                    principal.userId().contains("@") ? principal.userId() : principal.userId() + "@tenant.local",
                    principal.userId(),
                    null,
                    "jwt",
                    principal.groups(),
                    principal.isSystemAdmin(),
                    "ACTIVE",
                    java.time.Instant.now(),
                    java.time.Instant.now()
                ));
            } catch (Exception e) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "error", "INVALID_TOKEN",
                    "message", e.getMessage() != null ? e.getMessage() : "Bearer token invalid or expired"
                ));
            }
        }

        if (xUserId != null && !xUserId.isBlank()) {
            Optional<UserAccount> userOpt = userManagementService.getUser(tenantId, xUserId);
            if (userOpt.isPresent()) {
                return ResponseEntity.ok(userOpt.get());
            }
            return ResponseEntity.ok(new UserAccount(
                xUserId, tenantId, xUserId.contains("@") ? xUserId : xUserId + "@company.com",
                xUserId, null, "header", List.of("operator"), false, "ACTIVE",
                java.time.Instant.now(), java.time.Instant.now()
            ));
        }

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
            "error", "UNAUTHENTICATED",
            "message", "Missing Authorization Bearer token or caller headers"
        ));
    }

    /**
     * Lists all registered user accounts for the tenant.
     */
    @GetMapping("/users")
    public ResponseEntity<List<UserAccount>> listUsers(
        @RequestParam(value = "tenantId", required = false) @Nullable String tenantId
    ) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
        return ResponseEntity.ok(userManagementService.listUsers(resolvedTenant));
    }

    /**
     * Updates assigned RBAC groups for a user account.
     */
    @PutMapping("/users/{userId}/groups")
    public ResponseEntity<?> updateUserGroups(
        @PathVariable("userId") String userId,
        @RequestParam(value = "tenantId", required = false) @Nullable String tenantId,
        @RequestBody UpdateGroupsRequest request
    ) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
        userManagementService.updateUserGroups(resolvedTenant, userId, request.groups());
        return ResponseEntity.ok(Map.of(
            "status", "UPDATED",
            "userId", userId,
            "groups", request.groups()
        ));
    }

    /**
     * Activates or suspends a user account.
     */
    @PutMapping("/users/{userId}/status")
    public ResponseEntity<?> updateUserStatus(
        @PathVariable("userId") String userId,
        @RequestParam(value = "tenantId", required = false) @Nullable String tenantId,
        @RequestBody UpdateStatusRequest request
    ) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
        userManagementService.updateUserStatus(resolvedTenant, userId, request.status());
        return ResponseEntity.ok(Map.of(
            "status", "UPDATED",
            "userId", userId,
            "accountStatus", request.status()
        ));
    }
}

package com.agentplatform.security.auth;

import com.agentplatform.api.AuthController;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthAndUserManagementTest {

    private GoogleOAuthProvider googleProvider;
    private GenericOIDCProvider oktaProvider;
    private StaticAuthProvider staticProvider;
    private IdentityProviderRegistry providerRegistry;
    private InMemoryUserRepository userRepository;
    private PlatformTokenService tokenService;
    private UserManagementService userManagementService;
    private AuthController authController;

    @BeforeEach
    void setUp() {
        googleProvider = new GoogleOAuthProvider(
            "google-client-id-123.apps.googleusercontent.com",
            "google-client-secret-xyz",
            "http://localhost:5173/auth/callback/google",
            List.of("company.com", "acme.corp"),
            List.of("admin@company.com"),
            List.of("operator", "engineering"),
            null,
            null
        );

        oktaProvider = new GenericOIDCProvider(
            "okta",
            "Okta SSO",
            "okta-client-id-456",
            "okta-secret-789",
            "https://acme.okta.com/oauth2/v1/authorize",
            "https://acme.okta.com/oauth2/v1/token",
            "https://acme.okta.com/oauth2/v1/userinfo",
            List.of("okta-users"),
            null,
            null
        );

        var staticConfig = new com.agentplatform.config.PlatformProperties.StaticAuth(
            true, null, null, null, null
        );
        staticProvider = new StaticAuthProvider(staticConfig);

        providerRegistry = new IdentityProviderRegistry();
        providerRegistry.registerProvider(googleProvider);
        providerRegistry.registerProvider(oktaProvider);
        providerRegistry.registerProvider(staticProvider);

        userRepository = new InMemoryUserRepository();
        tokenService = new PlatformTokenService(
            "super-secret-test-jwt-signing-key-32-bytes-long!",
            3600,
            null
        );

        userManagementService = new UserManagementService(
            userRepository,
            providerRegistry,
            tokenService,
            List.of("admin@company.com"),
            List.of("operator", "engineering")
        );

        authController = new AuthController(
            userManagementService,
            providerRegistry,
            tokenService
        );
    }

    @Test
    @DisplayName("Google Provider: Constructs compliant OAuth 2.0 authorization URL with hd domain hint")
    void testGoogleAuthorizationUrl() {
        String url = googleProvider.getAuthorizationUrl("state-abc-123", "http://localhost:5173/callback");
        assertThat(url).contains("https://accounts.google.com/o/oauth2/v2/auth");
        assertThat(url).contains("client_id=google-client-id-123.apps.googleusercontent.com");
        assertThat(url).contains("scope=openid+email+profile");
        assertThat(url).contains("state=state-abc-123");
        assertThat(url).contains("redirect_uri=http%3A%2F%2Flocalhost%3A5173%2Fcallback");
        assertThat(url).contains("prompt=select_account");
    }

    @Test
    @DisplayName("Google Provider: Domain restriction enforces allowed company domains")
    void testGoogleDomainRestriction() {
        // Allowed domain company.com succeeds
        UserProfile profile = googleProvider.verifyCredential("mock-google:jane@company.com", null);
        assertThat(profile.email()).isEqualTo("jane@company.com");
        assertThat(profile.provider()).isEqualTo("google");

        // Forbidden domain external.org fails with Security/IllegalArgument exception
        assertThatThrownBy(() -> googleProvider.verifyCredential("mock-google:intruder@external.org", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("not permitted");
    }

    @Test
    @DisplayName("Provider Registry: Pluggable discovery lists Google, Okta, and Static")
    void testProviderRegistry() {
        var providers = providerRegistry.listProviders();
        assertThat(providers).hasSize(3);
        assertThat(providers).extracting(IdentityProviderRegistry.ProviderInfo::providerId)
            .containsExactly("google", "okta", "static");
        assertThat(providers).extracting(IdentityProviderRegistry.ProviderInfo::configured)
            .containsOnly(true);
    }

    @Test
    @DisplayName("PlatformTokenService: Signs HMAC-SHA256 JWT, verifies claims, and catches tampering")
    void testPlatformJwtTokenLifecycle() {
        UserAccount account = new UserAccount(
            "google:user-001",
            "tenant-alpha",
            "sarah@company.com",
            "Sarah Connor",
            "https://avatar.url/sarah",
            "google",
            List.of("engineering", "devops"),
            false,
            "ACTIVE",
            Instant.now(),
            Instant.now()
        );

        String jwt = tokenService.generateToken(account);
        assertThat(jwt).isNotBlank();
        assertThat(jwt.split("\\.")).hasSize(3);

        UserPrincipal principal = tokenService.verifyToken(jwt);
        assertThat(principal.userId()).isEqualTo("google:user-001");
        assertThat(principal.tenantId()).isEqualTo("tenant-alpha");
        assertThat(principal.groups()).containsExactly("engineering", "devops");
        assertThat(principal.isSystemAdmin()).isFalse();

        // Tampering with payload signature must be rejected
        String[] parts = jwt.split("\\.");
        String tamperedJwt = parts[0] + "." + parts[1] + "tampered." + parts[2];
        assertThatThrownBy(() -> tokenService.verifyToken(tamperedJwt))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("User Management: Just-In-Time (JIT) provisioning for regular user assigns default groups")
    void testJitProvisioningRegularUser() {
        var authRes = userManagementService.authenticateAndProvision(
            "default-tenant",
            "google",
            "mock-google:alex@company.com",
            null
        );

        assertThat(authRes.token()).isNotBlank();
        assertThat(authRes.user().email()).isEqualTo("alex@company.com");
        assertThat(authRes.user().groups()).containsExactly("operator", "engineering");
        assertThat(authRes.user().isSystemAdmin()).isFalse();
        assertThat(authRes.user().status()).isEqualTo("ACTIVE");

        // Verify stored in repository
        var stored = userRepository.findByEmail("default-tenant", "alex@company.com");
        assertThat(stored).isPresent();
        assertThat(stored.get().userId()).isEqualTo(authRes.user().userId());
    }

    @Test
    @DisplayName("User Management: JIT provisioning for admin email assigns isSystemAdmin=true and admins group")
    void testJitProvisioningAdminUser() {
        var authRes = userManagementService.authenticateAndProvision(
            "default-tenant",
            "google",
            "mock-google:admin@company.com",
            null
        );

        assertThat(authRes.user().email()).isEqualTo("admin@company.com");
        assertThat(authRes.user().isSystemAdmin()).isTrue();
        assertThat(authRes.user().groups()).contains("admins", "platform-admin");
    }

    @Test
    @DisplayName("User Management: Repeat login updates lastLoginAt without resetting custom groups")
    void testRepeatLoginPreservesCustomGroups() {
        // Initial login
        var firstAuth = userManagementService.authenticateAndProvision(
            "default-tenant", "google", "mock-google:dev@company.com", null
        );
        String userId = firstAuth.user().userId();

        // Admin updates user's custom groups
        userManagementService.updateUserGroups("default-tenant", userId, List.of("custom-lead", "billing-admin"));

        // Second login
        var secondAuth = userManagementService.authenticateAndProvision(
            "default-tenant", "google", "mock-google:dev@company.com", null
        );

        assertThat(secondAuth.user().groups()).containsExactly("custom-lead", "billing-admin");
        assertThat(secondAuth.user().lastLoginAt()).isAfterOrEqualTo(firstAuth.user().lastLoginAt());
    }

    @Test
    @DisplayName("User Management: Suspended user account is rejected on login attempt")
    void testSuspendedUserRejected() {
        var authRes = userManagementService.authenticateAndProvision(
            "default-tenant", "google", "mock-google:suspended@company.com", null
        );
        String userId = authRes.user().userId();

        // Suspend user
        userManagementService.updateUserStatus("default-tenant", userId, "SUSPENDED");

        assertThatThrownBy(() -> userManagementService.authenticateAndProvision(
            "default-tenant", "google", "mock-google:suspended@company.com", null
        ))
            .isInstanceOf(SecurityException.class)
            .hasMessageContaining("suspended");
    }

    @Test
    @DisplayName("AuthController: Full REST endpoints (providers, token exchange, me, user management)")
    void testAuthControllerEndpoints() {
        // 1. GET /v1/auth/providers
        var providersResp = authController.getProviders();
        assertThat(providersResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(providersResp.getBody()).hasSize(3);

        // 2. GET /v1/auth/providers/google/url
        var urlResp = authController.getAuthorizationUrl("google", "http://localhost:5173/callback", "xyz-state");
        assertThat(urlResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(urlResp.getBody()).isInstanceOf(Map.class);
        Map<?, ?> urlBody = (Map<?, ?>) urlResp.getBody();
        assertThat(urlBody.get("authorizationUrl").toString()).contains("accounts.google.com");

        // 3. POST /v1/auth/token/google
        var tokenResp = authController.authenticateWithProvider("google", new AuthController.TokenExchangeRequest(
            "mock-google:elena@company.com", "http://localhost:5173/callback", "default-tenant"
        ));
        assertThat(tokenResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(tokenResp.getBody()).isInstanceOf(UserManagementService.AuthResult.class);
        var authResult = (UserManagementService.AuthResult) tokenResp.getBody();
        String jwt = authResult.token();

        // 4. GET /v1/auth/me with Bearer JWT
        var meResp = authController.getCurrentUser("Bearer " + jwt, null, null);
        assertThat(meResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(meResp.getBody()).isInstanceOf(UserAccount.class);
        var me = (UserAccount) meResp.getBody();
        assertThat(me.email()).isEqualTo("elena@company.com");

        // 5. GET /v1/users
        var usersResp = authController.listUsers("default-tenant");
        assertThat(usersResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(usersResp.getBody()).isNotEmpty();

        // 6. PUT /v1/users/{userId}/groups
        var groupUpdateResp = authController.updateUserGroups(me.userId(), "default-tenant", new AuthController.UpdateGroupsRequest(
            List.of("engineering", "security-officer")
        ));
        assertThat(groupUpdateResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        var updatedUser = userManagementService.getUser("default-tenant", me.userId()).orElseThrow();
        assertThat(updatedUser.groups()).containsExactly("engineering", "security-officer");
    }

    @Test
    @DisplayName("StaticAuthProvider: Admin, Write, Execute, Read role logins and password verification")
    void testStaticAuthRolesAndPasswords() {
        // 1. Admin login
        UserProfile adminProfile = staticProvider.verifyCredential("admin:admin123", null);
        assertThat(adminProfile.email()).isEqualTo("admin@company.com");
        assertThat(adminProfile.rawClaims().get("isSystemAdmin")).isEqualTo(true);
        assertThat(adminProfile.rawClaims().get("groups")).asList().contains("platform-admin", "admins");

        // 2. Write role login (supports both 'write' and 'writer' handles)
        UserProfile writeProfile = staticProvider.verifyCredential("writer:write123", null);
        assertThat(writeProfile.email()).isEqualTo("writer@company.com");
        assertThat(writeProfile.rawClaims().get("groups")).asList().contains("engineering", "spec-writer", "operator");

        UserProfile writeProfileByRole = staticProvider.verifyCredential("write:write123", null);
        assertThat(writeProfileByRole.email()).isEqualTo("writer@company.com");

        // 3. Execute role login ('execute' or 'executor')
        UserProfile execProfile = staticProvider.verifyCredential("executor:exec123", null);
        assertThat(execProfile.email()).isEqualTo("executor@company.com");
        assertThat(execProfile.rawClaims().get("groups")).asList().contains("operator", "executor");

        // 4. Read role login ('read' or 'reader')
        UserProfile readProfile = staticProvider.verifyCredential("reader:read123", null);
        assertThat(readProfile.email()).isEqualTo("reader@company.com");
        assertThat(readProfile.rawClaims().get("groups")).asList().contains("viewer", "reader");

        // 5. JSON format credential
        UserProfile jsonProfile = staticProvider.verifyCredential(
            "{\"role\":\"write\",\"password\":\"write123\"}", null
        );
        assertThat(jsonProfile.email()).isEqualTo("writer@company.com");

        // 6. Base64 format credential: "admin:admin123" -> "YWRtaW46YWRtaW4xMjM="
        String b64 = java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        UserProfile b64Profile = staticProvider.verifyCredential(b64, null);
        assertThat(b64Profile.email()).isEqualTo("admin@company.com");

        // 7. Wrong password rejected
        assertThatThrownBy(() -> staticProvider.verifyCredential("admin:wrongpassword", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Invalid password");

        // 8. Unknown role rejected
        assertThatThrownBy(() -> staticProvider.verifyCredential("nonexistent:pass", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Invalid username or role");
    }

    @Test
    @DisplayName("StaticAuthProvider: End-to-end token exchange and JIT provisioning in UserManagementService")
    void testStaticAuthEndToEndTokenExchange() {
        // Authenticate with static writer credentials
        var result = userManagementService.authenticateAndProvision(
            "default-tenant", "static", "writer:write123", null
        );

        assertThat(result.token()).isNotBlank();
        assertThat(result.user().email()).isEqualTo("writer@company.com");
        assertThat(result.user().groups()).contains("engineering", "spec-writer");
        assertThat(result.user().isSystemAdmin()).isFalse();

        // Verify token resolves caller principal correctly
        var principal = tokenService.verifyToken(result.token());
        assertThat(principal.userId()).isEqualTo("writer");
        assertThat(principal.groups()).contains("engineering", "spec-writer");
        assertThat(principal.isSystemAdmin()).isFalse();

        // Now authenticate with admin credentials
        var adminResult = userManagementService.authenticateAndProvision(
            "default-tenant", "static", "admin:admin123", null
        );
        assertThat(adminResult.user().isSystemAdmin()).isTrue();
        assertThat(adminResult.user().groups()).contains("platform-admin", "admins");
    }

    @Test
    @DisplayName("StaticAuthProvider: Respects enabled/disabled configuration flag")
    void testStaticAuthDisabled() {
        var disabledConfig = new com.agentplatform.config.PlatformProperties.StaticAuth(
            false, null, null, null, null
        );
        var disabledProvider = new StaticAuthProvider(disabledConfig);
        assertThat(disabledProvider.isConfigured()).isFalse();

        assertThatThrownBy(() -> disabledProvider.verifyCredential("admin:admin123", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("disabled");
    }
}

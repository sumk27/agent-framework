package com.agentplatform.security.auth;

import com.agentplatform.config.PlatformProperties.StaticAuth;
import com.agentplatform.config.PlatformProperties.StaticUser;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Configurable Static Identity Provider.
 * Supports static role-based authentication (admin, write, read, execute) with dedicated passwords.
 * Provides constant-time password verification and normalized UserProfile extraction.
 */
public class StaticAuthProvider implements IdentityProvider {

    public record StaticUserConfig(
        String role,
        String username,
        String password,
        String email,
        String name,
        List<String> groups,
        boolean isSystemAdmin
    ) {}

    private final boolean enabled;
    private final Map<String, StaticUserConfig> userMap = new HashMap<>();

    public StaticAuthProvider(StaticAuth config) {
        this.enabled = config.enabled();
        registerUser("admin", config.admin());
        registerUser("write", config.write());
        registerUser("writer", config.write());
        registerUser("read", config.read());
        registerUser("reader", config.read());
        registerUser("execute", config.execute());
        registerUser("executor", config.execute());
    }

    private void registerUser(String roleKey, @Nullable StaticUser u) {
        if (u == null || u.username() == null || u.username().isBlank()) return;
        var userConfig = new StaticUserConfig(
            roleKey,
            u.username(),
            u.password(),
            u.email(),
            u.name(),
            u.groups(),
            u.isSystemAdmin()
        );
        userMap.put(roleKey.toLowerCase(Locale.ROOT), userConfig);
        userMap.put(u.username().toLowerCase(Locale.ROOT), userConfig);
        if (u.email() != null && !u.email().isBlank()) {
            userMap.put(u.email().toLowerCase(Locale.ROOT), userConfig);
        }
    }

    @Override
    public String providerId() {
        return "static";
    }

    @Override
    public String displayName() {
        return "Static Role Credentials";
    }

    @Override
    public boolean isConfigured() {
        return enabled;
    }

    @Override
    public String getAuthorizationUrl(String state, @Nullable String redirectUri) {
        return "";
    }

    @Override
    public UserProfile verifyCredential(String credentialOrCode, @Nullable String redirectUri) {
        if (!enabled) {
            throw new IllegalArgumentException("Static authentication is disabled by configuration");
        }

        if (credentialOrCode == null || credentialOrCode.isBlank()) {
            throw new IllegalArgumentException("Static credential cannot be blank");
        }

        String raw = credentialOrCode.trim();

        // 1. Handle mock prefix: mock-static:admin or mock-static:admin:admin123
        if (raw.startsWith("mock-static:")) {
            raw = raw.substring("mock-static:".length()).trim();
        }

        String username = "";
        String password = "";

        // 2. Try JSON format: {"username":"admin","password":"..."} or {"role":"write","password":"..."}
        if (raw.startsWith("{") && raw.endsWith("}")) {
            username = extractJsonField(raw, "username");
            if (username.isBlank()) {
                username = extractJsonField(raw, "role");
            }
            password = extractJsonField(raw, "password");
        } else if (raw.contains(":")) {
            // 3. Colon-delimited format: username:password
            int idx = raw.indexOf(':');
            username = raw.substring(0, idx).trim();
            password = raw.substring(idx + 1).trim();
        } else {
            // 4. Try base64 decoding in case credential is base64(username:password)
            try {
                byte[] decoded = Base64.getDecoder().decode(raw);
                String decodedStr = new String(decoded, StandardCharsets.UTF_8);
                if (decodedStr.contains(":")) {
                    int idx = decodedStr.indexOf(':');
                    username = decodedStr.substring(0, idx).trim();
                    password = decodedStr.substring(idx + 1).trim();
                } else {
                    username = raw;
                }
            } catch (Exception e) {
                username = raw;
            }
        }

        String normalizedKey = username.toLowerCase(Locale.ROOT);
        StaticUserConfig user = userMap.get(normalizedKey);
        if (user == null) {
            throw new IllegalArgumentException("Invalid username or role for static authentication: " + username);
        }

        // Constant-time password check
        if (!slowEquals(user.password(), password)) {
            throw new IllegalArgumentException("Invalid password for static user: " + user.username());
        }

        Map<String, Object> claims = new HashMap<>();
        claims.put("groups", user.groups());
        claims.put("isSystemAdmin", user.isSystemAdmin());
        claims.put("role", user.role());

        return new UserProfile(
            user.username(),
            user.email(),
            user.name(),
            null,
            "static",
            null,
            claims
        );
    }

    private static String extractJsonField(String json, String field) {
        String pattern = "\"" + field + "\"\\s*:\\s*\"([^\"]*)\"";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(json);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    private static boolean slowEquals(String a, String b) {
        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(aBytes, bBytes);
    }
}

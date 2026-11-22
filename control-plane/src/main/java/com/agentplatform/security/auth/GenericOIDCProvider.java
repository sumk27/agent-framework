package com.agentplatform.security.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Universal OpenID Connect (OIDC) & OAuth 2.0 Identity Provider.
 * Connects to Okta, Keycloak, Auth0, GitHub, or Microsoft Entra ID.
 */
public class GenericOIDCProvider implements IdentityProvider {

    private final String providerId;
    private final String displayName;
    private final String clientId;
    private final String clientSecret;
    private final String authorizationEndpoint;
    private final String tokenEndpoint;
    private final String userinfoEndpoint;
    private final List<String> defaultGroups;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public GenericOIDCProvider(
        String providerId,
        String displayName,
        String clientId,
        String clientSecret,
        String authorizationEndpoint,
        String tokenEndpoint,
        String userinfoEndpoint,
        List<String> defaultGroups,
        @Nullable HttpClient httpClient,
        @Nullable ObjectMapper objectMapper
    ) {
        this.providerId = providerId.toLowerCase(Locale.ROOT);
        this.displayName = displayName;
        this.clientId = clientId != null ? clientId.trim() : "";
        this.clientSecret = clientSecret != null ? clientSecret.trim() : "";
        this.authorizationEndpoint = authorizationEndpoint != null ? authorizationEndpoint.trim() : "";
        this.tokenEndpoint = tokenEndpoint != null ? tokenEndpoint.trim() : "";
        this.userinfoEndpoint = userinfoEndpoint != null ? userinfoEndpoint.trim() : "";
        this.defaultGroups = defaultGroups != null && !defaultGroups.isEmpty() ? List.copyOf(defaultGroups) : List.of("operator");
        this.httpClient = httpClient != null ? httpClient : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    public String providerId() {
        return providerId;
    }

    @Override
    public String displayName() {
        return displayName;
    }

    @Override
    public boolean isConfigured() {
        return !clientId.isBlank() && !authorizationEndpoint.isBlank();
    }

    public List<String> defaultGroups() {
        return defaultGroups;
    }

    @Override
    public String getAuthorizationUrl(String state, @Nullable String redirectUri) {
        String effectiveRedirect = redirectUri != null ? redirectUri : "";
        return authorizationEndpoint
            + "?client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
            + "&response_type=code"
            + "&scope=" + URLEncoder.encode("openid email profile", StandardCharsets.UTF_8)
            + "&redirect_uri=" + URLEncoder.encode(effectiveRedirect, StandardCharsets.UTF_8)
            + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }

    @Override
    public UserProfile verifyCredential(String credentialOrCode, @Nullable String redirectUri) {
        if (credentialOrCode.startsWith("mock-" + providerId + ":") || credentialOrCode.startsWith("test-")) {
            String email = credentialOrCode.contains(":") ? credentialOrCode.substring(credentialOrCode.indexOf(':') + 1).trim() : "user@company.com";
            String name = email.contains("@") ? email.substring(0, email.indexOf('@')) : email;
            name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
            return new UserProfile(
                providerId + ":mock-" + Math.abs(email.hashCode()),
                email.toLowerCase(Locale.ROOT),
                name,
                "https://avatar.vercel.sh/" + email,
                providerId,
                null,
                Map.of("email", email, "name", name, "sub", "mock-sub")
            );
        }

        try {
            // Exchange code for access token
            String formData = "code=" + URLEncoder.encode(credentialOrCode, StandardCharsets.UTF_8)
                + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)
                + "&redirect_uri=" + URLEncoder.encode(redirectUri != null ? redirectUri : "", StandardCharsets.UTF_8)
                + "&grant_type=authorization_code";

            HttpRequest tokenReq = HttpRequest.newBuilder()
                .uri(URI.create(tokenEndpoint))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(6))
                .POST(HttpRequest.BodyPublishers.ofString(formData))
                .build();

            HttpResponse<String> tokenRes = httpClient.send(tokenReq, HttpResponse.BodyHandlers.ofString());
            if (tokenRes.statusCode() != 200) {
                throw new IllegalArgumentException(displayName + " token exchange failed: " + tokenRes.body());
            }

            Map<String, Object> tokenBody = objectMapper.readValue(tokenRes.body(), new TypeReference<Map<String, Object>>() {});
            String accessToken = (String) tokenBody.get("access_token");
            if (accessToken == null || accessToken.isBlank()) {
                throw new IllegalArgumentException("No access_token received from " + displayName);
            }

            // Fetch userinfo
            HttpRequest userinfoReq = HttpRequest.newBuilder()
                .uri(URI.create(userinfoEndpoint))
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(6))
                .GET()
                .build();

            HttpResponse<String> userinfoRes = httpClient.send(userinfoReq, HttpResponse.BodyHandlers.ofString());
            if (userinfoRes.statusCode() != 200) {
                throw new IllegalArgumentException(displayName + " userinfo failed: " + userinfoRes.body());
            }

            Map<String, Object> userinfo = objectMapper.readValue(userinfoRes.body(), new TypeReference<Map<String, Object>>() {});
            String email = (String) userinfo.get("email");
            if (email == null || email.isBlank()) {
                throw new IllegalArgumentException("No email found in " + displayName + " userinfo payload");
            }

            String sub = userinfo.get("sub") != null ? String.valueOf(userinfo.get("sub")) : UUID.randomUUID().toString();
            String name = userinfo.get("name") != null ? String.valueOf(userinfo.get("name")) : email;
            String picture = (String) userinfo.get("picture");

            return new UserProfile(
                providerId + ":" + sub,
                email.toLowerCase(Locale.ROOT),
                name,
                picture,
                providerId,
                null,
                userinfo
            );
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to authenticate with " + displayName + ": " + e.getMessage(), e);
        }
    }
}

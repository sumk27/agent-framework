package com.agentplatform.security.auth;

import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * Enterprise Platform JWT Token Service.
 * Implements RFC 7519 standard HMAC-SHA256 token generation and timing-attack-resistant verification
 * without third-party JWT library dependencies.
 */
public class PlatformTokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder B64_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DECODER = Base64.getUrlDecoder();

    private final String secretKey;
    private final long expirationSeconds;
    private final ObjectMapper objectMapper;

    public PlatformTokenService(
        String secretKey,
        long expirationSeconds,
        @Nullable ObjectMapper objectMapper
    ) {
        this.secretKey = (secretKey != null && !secretKey.isBlank()) 
            ? secretKey 
            : "default-development-jwt-signing-secret-change-in-production-32bytes";
        this.expirationSeconds = expirationSeconds > 0 ? expirationSeconds : 86400; // 24 hours
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    public PlatformTokenService(String secretKey) {
        this(secretKey, 86400, null);
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    /**
     * Issues a signed platform JWT for an authenticated user.
     */
    public String generateToken(UserAccount user) {
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + expirationSeconds;

            Map<String, Object> header = Map.of(
                "alg", "HS256",
                "typ", "JWT"
            );

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sub", user.userId());
            payload.put("email", user.email());
            payload.put("name", user.name());
            payload.put("tenantId", user.tenantId());
            payload.put("groups", user.groups());
            payload.put("isSystemAdmin", user.isSystemAdmin());
            payload.put("provider", user.provider());
            payload.put("iat", now);
            payload.put("exp", exp);

            String encodedHeader = B64_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
            String encodedPayload = B64_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));

            String contentToSign = encodedHeader + "." + encodedPayload;
            String signature = sign(contentToSign);

            return contentToSign + "." + signature;
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate platform JWT token: " + e.getMessage(), e);
        }
    }

    /**
     * Verifies the authenticity and expiration of a platform token and extracts the UserPrincipal.
     *
     * @param token Compact serialized JWT token.
     * @return Validated UserPrincipal for RBAC policy decisions.
     * @throws IllegalArgumentException If token is malformed, has invalid signature, or is expired.
     */
    public UserPrincipal verifyToken(String token) {
        Map<String, Object> claims = parseAndVerifyClaims(token);

        String userId = (String) claims.get("sub");
        String tenantId = (String) claims.get("tenantId");
        if (userId == null || userId.isBlank() || tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Token is missing mandatory 'sub' or 'tenantId' claims");
        }

        List<String> groups = new ArrayList<>();
        Object groupsObj = claims.get("groups");
        if (groupsObj instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    groups.add(String.valueOf(item));
                }
            }
        }

        Object adminObj = claims.get("isSystemAdmin");
        boolean isSystemAdmin = "true".equalsIgnoreCase(String.valueOf(adminObj)) || Boolean.TRUE.equals(adminObj);

        return new UserPrincipal(userId, tenantId, groups, isSystemAdmin);
    }

    /**
     * Parses and cryptographically verifies claims from a platform JWT token.
     */
    public Map<String, Object> parseAndVerifyClaims(String token) {
        Objects.requireNonNull(token, "token must not be null");

        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Malformed JWT: Expected exactly 3 segments but found " + parts.length);
        }

        String contentToSign = parts[0] + "." + parts[1];
        String expectedSignature = sign(contentToSign);

        // Constant-time comparison to prevent timing attacks
        byte[] expectedBytes = expectedSignature.getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = parts[2].getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
            throw new IllegalArgumentException("Invalid JWT signature");
        }

        try {
            byte[] payloadBytes = B64_DECODER.decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<Map<String, Object>>() {});

            Object expObj = claims.get("exp");
            if (expObj instanceof Number num) {
                long exp = num.longValue();
                if (Instant.now().getEpochSecond() > exp) {
                    throw new IllegalArgumentException("JWT token has expired (exp=" + exp + ")");
                }
            }

            return claims;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to decode JWT payload: " + e.getMessage(), e);
        }
    }

    private String sign(String content) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(keySpec);
            byte[] signatureBytes = mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
            return B64_ENCODER.encodeToString(signatureBytes);
        } catch (Exception e) {
            throw new RuntimeException("HMAC signing failed: " + e.getMessage(), e);
        }
    }
}

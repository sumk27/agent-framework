package com.agentplatform.security.secrets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * NIST SP 800-38D Compliant AES-256-GCM Envelope Encryptor.
 * Protects credentials at rest in persistence stores (DynamoDB, PostgreSQL).
 *
 * <p>Security Properties:
 * <ul>
 *   <li>AES-256-GCM authenticated encryption with 128-bit integrity tag.</li>
 *   <li>Cryptographically secure 96-bit (12-byte) random initialization vector (IV) per record.</li>
 *   <li>Tenant-binding via Additional Authenticated Data (AAD) to prevent cross-tenant ciphertext swapping.</li>
 *   <li>Transparent backward compatibility: unencrypted legacy secrets are accepted and automatically upgraded on write.</li>
 * </ul>
 */
@Component
public class KmsEnvelopeEncryptor {

    private static final Logger log = LoggerFactory.getLogger(KmsEnvelopeEncryptor.class);

    public static final String CIPHERTEXT_PREFIX = "enc:v1:";
    private static final int GCM_IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final String ALGORITHM = "AES/GCM/NoPadding";

    private final SecretKey masterKey;
    private final SecureRandom secureRandom;

    @Autowired
    public KmsEnvelopeEncryptor() {
        this(resolveMasterKeyFromEnv());
    }

    public KmsEnvelopeEncryptor(byte[] keyBytes) {
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("Master KMS key must be exactly 256 bits (32 bytes), got " + keyBytes.length + " bytes");
        }
        this.masterKey = new SecretKeySpec(keyBytes, "AES");
        this.secureRandom = new SecureRandom();
    }

    private static byte[] resolveMasterKeyFromEnv() {
        String envKey = System.getenv("PLATFORM_KMS_MASTER_KEY");
        if (envKey != null && !envKey.isBlank()) {
            try {
                byte[] decoded = Base64.getDecoder().decode(envKey.trim());
                if (decoded.length == 32) return decoded;
            } catch (IllegalArgumentException e) {
                log.warn("Invalid base64 in PLATFORM_KMS_MASTER_KEY, deriving SHA-256 hash instead");
            }
            try {
                var md = java.security.MessageDigest.getInstance("SHA-256");
                return md.digest(envKey.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Failed to derive SHA-256 master key", e);
            }
        }
        // Safe development fallback key
        byte[] defaultDevKey = new byte[32];
        new SecureRandom().nextBytes(defaultDevKey);
        String profiles = System.getenv("SPRING_PROFILES_ACTIVE");
        String clusterEnv = System.getenv("ENVIRONMENT");
        boolean isCluster = (profiles != null && (profiles.contains("cluster") || profiles.contains("prod")))
                || (clusterEnv != null && clusterEnv.equalsIgnoreCase("prod"));
        if (isCluster) {
            log.error("CRITICAL SECURITY MISCONFIGURATION: PLATFORM_KMS_MASTER_KEY is not configured in cluster/prod mode! "
                    + "Multi-node deployments must set a persistent 256-bit key in .env to prevent split-key decryption failures.");
        } else {
            log.info("Initialized ephemeral in-memory 256-bit KMS Master Key for development environment");
        }
        return defaultDevKey;
    }

    /**
     * Encrypts plaintext using AES-256-GCM bound to the tenant context.
     *
     * @param plaintext The sensitive secret to protect
     * @param tenantId The tenant identifier used as Additional Authenticated Data (AAD)
     * @return Prefixed ciphertext string "enc:v1:<base64(iv + ciphertext + tag)>"
     */
    public String encrypt(String plaintext, String tenantId) {
        if (plaintext == null || plaintext.isBlank()) {
            return "";
        }
        if (plaintext.startsWith(CIPHERTEXT_PREFIX)) {
            // Already encrypted
            return plaintext;
        }

        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, spec);
            cipher.updateAAD(tenantId.getBytes(StandardCharsets.UTF_8));

            byte[] cipherBytes = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer buffer = ByteBuffer.allocate(iv.length + cipherBytes.length);
            buffer.put(iv);
            buffer.put(cipherBytes);

            return CIPHERTEXT_PREFIX + Base64.getEncoder().encodeToString(buffer.array());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt secret payload: " + e.getMessage(), e);
        }
    }

    /**
     * Decrypts ciphertext using AES-256-GCM verifying tenant AAD authenticity.
     *
     * @param ciphertext The encrypted string
     * @param tenantId The tenant identifier used as Additional Authenticated Data (AAD)
     * @return Decrypted plaintext secret
     */
    public String decrypt(String ciphertext, String tenantId) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return "";
        }
        if (!ciphertext.startsWith(CIPHERTEXT_PREFIX)) {
            // Transparent fallback for unencrypted legacy secrets
            return ciphertext;
        }

        try {
            String payload = ciphertext.substring(CIPHERTEXT_PREFIX.length());
            byte[] raw = Base64.getDecoder().decode(payload);

            if (raw.length <= GCM_IV_LENGTH_BYTES) {
                throw new IllegalArgumentException("Corrupt ciphertext: payload too short");
            }

            ByteBuffer buffer = ByteBuffer.wrap(raw);
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            buffer.get(iv);

            byte[] cipherBytes = new byte[buffer.remaining()];
            buffer.get(cipherBytes);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.DECRYPT_MODE, masterKey, spec);
            cipher.updateAAD(tenantId.getBytes(StandardCharsets.UTF_8));

            byte[] decrypted = cipher.doFinal(cipherBytes);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt secret payload (tenant mismatch or tampered ciphertext): " + e.getMessage(), e);
        }
    }
}

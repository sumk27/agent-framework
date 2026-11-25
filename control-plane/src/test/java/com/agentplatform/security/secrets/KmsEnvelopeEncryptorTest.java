package com.agentplatform.security.secrets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KmsEnvelopeEncryptorTest {

    private KmsEnvelopeEncryptor encryptor;

    @BeforeEach
    void setUp() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        encryptor = new KmsEnvelopeEncryptor(key);
    }

    @Test
    @DisplayName("Envelope Encryption: Encrypts with AES-256-GCM and decrypts back to original plaintext")
    void testEncryptDecrypt() {
        String secret = "sk-live-stripe-api-token-987654321";
        String tenantId = "tenant-payments";

        String ciphertext = encryptor.encrypt(secret, tenantId);

        assertThat(ciphertext).startsWith(KmsEnvelopeEncryptor.CIPHERTEXT_PREFIX);
        assertThat(ciphertext).isNotEqualTo(secret);

        String decrypted = encryptor.decrypt(ciphertext, tenantId);
        assertThat(decrypted).isEqualTo(secret);
    }

    @Test
    @DisplayName("Tenant Isolation: Decrypting ciphertext with mismatched tenant AAD throws exception")
    void testTenantIsolationAAD() {
        String secret = "super-confidential-payroll-key";
        String ciphertext = encryptor.encrypt(secret, "tenant-hr");

        // Attempting to decrypt with different tenant context must fail integrity check
        assertThatThrownBy(() -> encryptor.decrypt(ciphertext, "tenant-marketing"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to decrypt secret payload");
    }

    @Test
    @DisplayName("Zero-Downtime Migration: Unencrypted legacy plaintext is passed through cleanly")
    void testLegacyPlaintextPassthrough() {
        String legacyPlaintext = "raw-unencrypted-legacy-token";
        String result = encryptor.decrypt(legacyPlaintext, "tenant-alpha");
        assertThat(result).isEqualTo(legacyPlaintext);
    }

    @Test
    @DisplayName("Idempotence: Calling encrypt on already-encrypted ciphertext does not double-encrypt")
    void testDoubleEncryptIdempotent() {
        String secret = "db-password-123";
        String c1 = encryptor.encrypt(secret, "tenant-db");
        String c2 = encryptor.encrypt(c1, "tenant-db");
        assertThat(c2).isEqualTo(c1);
    }
}

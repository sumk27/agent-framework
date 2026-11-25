package com.agentplatform.security.secrets;

import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.InMemorySecurityStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SecretManagerTest {

    private ObjectMapper objectMapper;
    private HttpServer mockVaultServer;
    private int vaultPort;
    private final AtomicInteger vaultHitCount = new AtomicInteger(0);

    @BeforeEach
    void setUp() throws IOException {
        objectMapper = new ObjectMapper();
        vaultHitCount.set(0);

        // Start embedded mock Vault HTTP server
        mockVaultServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockVaultServer.createContext("/v1/secret/data/stripe", exchange -> {
            vaultHitCount.incrementAndGet();
            String response = """
                {
                  "data": {
                    "data": {
                      "api_key": "vlt_live_stripe_key_9988",
                      "webhook_secret": "whsec_1122"
                    }
                  }
                }
                """;
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        mockVaultServer.start();
        vaultPort = mockVaultServer.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (mockVaultServer != null) {
            mockVaultServer.stop(0);
        }
    }

    @Test
    @DisplayName("Vault Resolution: Resolves secret key from HashiCorp Vault KV v2")
    void testVaultSecretResolution() {
        String vaultUrl = "http://127.0.0.1:" + vaultPort;
        VaultSecretProvider vaultProvider = new VaultSecretProvider(
                objectMapper,
                java.net.http.HttpClient.newHttpClient(),
                vaultUrl,
                "mock-root-token"
        );

        SecretManager secretManager = new SecretManager(List.of(vaultProvider));

        Optional<String> secret = secretManager.resolveSecret("default-tenant", "vault://secret/data/stripe#api_key");
        assertThat(secret).isPresent();
        assertThat(secret.get()).isEqualTo("vlt_live_stripe_key_9988");
        assertThat(vaultHitCount.get()).isEqualTo(1);

        // Second call should hit the TTL cache and NOT call Vault HTTP server
        Optional<String> cached = secretManager.resolveSecret("default-tenant", "vault://secret/data/stripe#api_key");
        assertThat(cached).isPresent();
        assertThat(cached.get()).isEqualTo("vlt_live_stripe_key_9988");
        assertThat(vaultHitCount.get()).isEqualTo(1); // Still 1, verified cache hit!
    }

    @Test
    @DisplayName("AWS Secrets Manager: Resolves JSON field from secret string")
    void testAwsSecretsManagerResolution() {
        AwsSecretsManagerProvider awsProvider = new AwsSecretsManagerProvider(objectMapper);
        awsProvider.seedMockSecret("prod/db-credentials", "{\"password\":\"super_secret_db_pass_123\"}");

        SecretManager secretManager = new SecretManager(List.of(awsProvider));

        Optional<String> secret = secretManager.resolveSecret("default-tenant", "aws-sm://prod/db-credentials#password");
        assertThat(secret).isPresent();
        assertThat(secret.get()).isEqualTo("super_secret_db_pass_123");
    }

    @Test
    @DisplayName("Env Provider: Blocks sensitive forbidden environment variables")
    void testForbiddenEnvBlocked() {
        EnvSecretProvider envProvider = new EnvSecretProvider();
        SecretManager secretManager = new SecretManager(List.of(envProvider));

        Optional<String> forbidden = secretManager.resolveSecret("default-tenant", "env://PATH");
        assertThat(forbidden).isEmpty();
    }

    @Test
    @DisplayName("Fallback to SecurityCredentialStore: Resolves bare reference names transparently")
    void testFallbackToCredentialStore() {
        InMemorySecurityStore credStore = new InMemorySecurityStore();
        credStore.saveCredential(new CredentialRecord(
                "default-tenant", "GLOBAL", "default", "qdrant_prod_key",
                "qdrant-secret-token-7788", "API_KEY", Instant.now().plusSeconds(3600), Map.of()
        ));

        SecretManager secretManager = new SecretManager(List.of(new EnvSecretProvider()), credStore);

        Optional<String> secret = secretManager.resolveSecret("default-tenant", "qdrant_prod_key");
        assertThat(secret).isPresent();
        assertThat(secret.get()).isEqualTo("qdrant-secret-token-7788");
    }

    @Test
    @DisplayName("Cache Invalidation: Evicting a secret forces re-fetching on next call")
    void testCacheInvalidation() {
        String vaultUrl = "http://127.0.0.1:" + vaultPort;
        VaultSecretProvider vaultProvider = new VaultSecretProvider(
                objectMapper,
                java.net.http.HttpClient.newHttpClient(),
                vaultUrl,
                "mock-root-token"
        );

        SecretManager secretManager = new SecretManager(List.of(vaultProvider), null, Duration.ofMinutes(10));

        secretManager.resolveSecret("default-tenant", "vault://secret/data/stripe#api_key");
        assertThat(vaultHitCount.get()).isEqualTo(1);

        secretManager.invalidate("default-tenant", "vault://secret/data/stripe#api_key");

        secretManager.resolveSecret("default-tenant", "vault://secret/data/stripe#api_key");
        assertThat(vaultHitCount.get()).isEqualTo(2); // Cache was invalidated!
    }
}

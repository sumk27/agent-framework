package com.agentplatform.security.secrets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * HashiCorp Vault KV (v1 & v2) Secret Provider.
 * Resolves secret references formatted as:
 * <code>vault://secret/data/stripe#api_key</code> or <code>vault://secret/prod/db</code>.
 */
@Component
public class VaultSecretProvider implements SecretProvider {

    private static final Logger log = LoggerFactory.getLogger(VaultSecretProvider.class);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String vaultAddress;
    private final @Nullable String vaultToken;

    @Autowired
    public VaultSecretProvider(ObjectMapper objectMapper) {
        this(
            objectMapper,
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(),
            System.getenv("VAULT_ADDR") != null ? System.getenv("VAULT_ADDR") : "http://127.0.0.1:8200",
            System.getenv("VAULT_TOKEN")
        );
    }

    public VaultSecretProvider(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            String vaultAddress,
            @Nullable String vaultToken) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.vaultAddress = vaultAddress.replaceAll("/+$", "");
        this.vaultToken = vaultToken;
    }

    @Override
    public String protocol() {
        return "vault";
    }

    @Override
    public Optional<String> resolveSecret(String tenantId, SecretUri uri) throws Exception {
        if (vaultToken == null || vaultToken.isBlank()) {
            log.warn("Vault secret requested for '{}' but VAULT_TOKEN is not configured", uri.rawUri());
            return Optional.empty();
        }

        String path = uri.path().startsWith("/") ? uri.path().substring(1) : uri.path();
        String fullUrl = vaultAddress + "/v1/" + path;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(fullUrl))
                .timeout(Duration.ofSeconds(5))
                .header("X-Vault-Token", vaultToken)
                .header("X-Vault-Namespace", tenantId)
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404) {
            log.debug("Vault secret not found at path '{}'", path);
            return Optional.empty();
        }
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("Vault API error HTTP " + response.statusCode() + ": " + response.body());
        }

        JsonNode root = objectMapper.readTree(response.body());
        JsonNode dataNode = root.path("data");

        // Handle Vault KV v2 envelope (data.data) vs KV v1 (data)
        if (dataNode.has("data")) {
            dataNode = dataNode.path("data");
        }

        if (uri.key() != null) {
            if (dataNode.has(uri.key())) {
                return Optional.of(dataNode.get(uri.key()).asText());
            }
            log.warn("Vault path '{}' found but key '{}' does not exist in response", path, uri.key());
            return Optional.empty();
        }

        // If no specific key requested, return entire JSON string or single field
        if (dataNode.size() == 1) {
            return Optional.of(dataNode.elements().next().asText());
        }
        return Optional.of(dataNode.toString());
    }
}

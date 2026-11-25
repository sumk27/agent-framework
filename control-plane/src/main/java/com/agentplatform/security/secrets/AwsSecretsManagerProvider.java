package com.agentplatform.security.secrets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AWS Secrets Manager Provider.
 * Resolves secret references formatted as:
 * <code>aws-sm://prod/stripe-api#key</code> or <code>aws-sm://arn:aws:secretsmanager:region:acct:secret:name#field</code>.
 */
@Component
public class AwsSecretsManagerProvider implements SecretProvider {

    private static final Logger log = LoggerFactory.getLogger(AwsSecretsManagerProvider.class);

    private final ObjectMapper objectMapper;
    private final Map<String, String> localMockStore = new ConcurrentHashMap<>();

    public AwsSecretsManagerProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Seeds local mock secrets for test environments or local development.
     */
    public void seedMockSecret(String secretId, String secretValue) {
        localMockStore.put(secretId, secretValue);
    }

    @Override
    public String protocol() {
        return "aws-sm";
    }

    @Override
    public Optional<String> resolveSecret(String tenantId, SecretUri uri) throws Exception {
        String secretId = uri.path();

        // 1. Check local mock store (for unit tests / local simulation)
        String rawSecret = localMockStore.get(secretId);

        // 2. Fall back to environment variable mapping (e.g. AWS_SM_PROD_STRIPE_API)
        if (rawSecret == null) {
            String envVarName = "AWS_SM_" + secretId.replace("/", "_").replace("-", "_").toUpperCase();
            rawSecret = System.getenv(envVarName);
        }

        if (rawSecret == null) {
            log.debug("AWS Secrets Manager secret '{}' not found", secretId);
            return Optional.empty();
        }

        // If specific key requested and secret is JSON
        if (uri.key() != null && rawSecret.trim().startsWith("{")) {
            try {
                JsonNode root = objectMapper.readTree(rawSecret);
                if (root.has(uri.key())) {
                    return Optional.of(root.get(uri.key()).asText());
                }
            } catch (Exception e) {
                log.warn("Failed to parse JSON secret from AWS Secrets Manager for '{}': {}", secretId, e.getMessage());
            }
        }

        return Optional.of(rawSecret);
    }
}

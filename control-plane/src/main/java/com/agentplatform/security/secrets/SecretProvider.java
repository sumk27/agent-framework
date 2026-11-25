package com.agentplatform.security.secrets;

import java.util.Optional;

/**
 * Pluggable SPI for Enterprise Secret Providers.
 * Enables zero-trust integration with HashiCorp Vault, AWS Secrets Manager,
 * Google Cloud Secret Manager, and KMS.
 */
public interface SecretProvider {

    /**
     * The URI scheme protocol supported by this provider (e.g. "vault", "aws-sm", "env").
     */
    String protocol();

    /**
     * Resolves the secret value for a given tenant and URI.
     *
     * @param tenantId The tenant context
     * @param uri The parsed SecretUri containing path and key
     * @return Optional containing the resolved plaintext secret value, or empty if not found
     * @throws Exception if provider communication fails
     */
    Optional<String> resolveSecret(String tenantId, SecretUri uri) throws Exception;
}

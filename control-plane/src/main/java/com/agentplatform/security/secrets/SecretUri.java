package com.agentplatform.security.secrets;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;

/**
 * Universal Secret Reference URI Parser.
 *
 * Supported URI Schemes:
 * <ul>
 *   <li><code>vault://secret/data/stripe#api_key</code> (HashiCorp Vault KV v2)</li>
 *   <li><code>aws-sm://prod/db-credentials#password</code> (AWS Secrets Manager)</li>
 *   <li><code>gcp-sm://projects/123/secrets/stripe/versions/latest#key</code> (GCP Secret Manager)</li>
 *   <li><code>env://OPENAI_API_KEY</code> (Explicit OS Environment Variable)</li>
 *   <li><code>CRED_KEY_NAME</code> (Logical Bare Reference fallback)</li>
 * </ul>
 */
public record SecretUri(
    String scheme,
    String path,
    @Nullable String key,
    String rawUri
) {
    public SecretUri {
        Objects.requireNonNull(scheme, "scheme must not be null");
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(rawUri, "rawUri must not be null");
    }

    /**
     * Parses a raw secret reference string into a structured {@link SecretUri}.
     */
    public static SecretUri parse(String uriString) {
        if (uriString == null || uriString.isBlank()) {
            throw new IllegalArgumentException("Secret URI must not be null or blank");
        }

        String trimmed = uriString.trim();
        int schemeIdx = trimmed.indexOf("://");
        if (schemeIdx > 0) {
            String scheme = trimmed.substring(0, schemeIdx).toLowerCase();
            String remainder = trimmed.substring(schemeIdx + 3);

            String path;
            String key = null;
            int fragmentIdx = remainder.indexOf('#');
            if (fragmentIdx >= 0) {
                path = remainder.substring(0, fragmentIdx);
                key = remainder.substring(fragmentIdx + 1);
            } else {
                path = remainder;
            }

            return new SecretUri(scheme, path, key != null && !key.isBlank() ? key : null, trimmed);
        }

        // Bare identifier fallback (e.g. "OPENAI_API_KEY" or "stripe_secret")
        return new SecretUri("ref", trimmed, null, trimmed);
    }
}

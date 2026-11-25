package com.agentplatform.security.secrets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretUriTest {

    @Test
    @DisplayName("Parses Vault URI with path and key")
    void testParseVaultUri() {
        SecretUri uri = SecretUri.parse("vault://secret/data/stripe#api_key");
        assertThat(uri.scheme()).isEqualTo("vault");
        assertThat(uri.path()).isEqualTo("secret/data/stripe");
        assertThat(uri.key()).isEqualTo("api_key");
    }

    @Test
    @DisplayName("Parses AWS Secrets Manager URI with path and key")
    void testParseAwsSmUri() {
        SecretUri uri = SecretUri.parse("aws-sm://prod/db-credentials#password");
        assertThat(uri.scheme()).isEqualTo("aws-sm");
        assertThat(uri.path()).isEqualTo("prod/db-credentials");
        assertThat(uri.key()).isEqualTo("password");
    }

    @Test
    @DisplayName("Parses Env URI")
    void testParseEnvUri() {
        SecretUri uri = SecretUri.parse("env://OPENAI_API_KEY");
        assertThat(uri.scheme()).isEqualTo("env");
        assertThat(uri.path()).isEqualTo("OPENAI_API_KEY");
        assertThat(uri.key()).isNull();
    }

    @Test
    @DisplayName("Parses Bare Identifier as ref scheme")
    void testParseBareReference() {
        SecretUri uri = SecretUri.parse("stripe_prod_token");
        assertThat(uri.scheme()).isEqualTo("ref");
        assertThat(uri.path()).isEqualTo("stripe_prod_token");
        assertThat(uri.key()).isNull();
    }

    @Test
    @DisplayName("Throws on null or blank input")
    void testBlankInput() {
        assertThatThrownBy(() -> SecretUri.parse(""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

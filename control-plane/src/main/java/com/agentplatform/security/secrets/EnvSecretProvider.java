package com.agentplatform.security.secrets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/**
 * Explicit Environment Variable Secret Provider.
 * Allows local development and testing to source secrets explicitly via <code>env://VARIABLE_NAME</code>
 * while enforcing security boundaries against dangerous or forbidden variables.
 */
@Component
public class EnvSecretProvider implements SecretProvider {

    private static final Logger log = LoggerFactory.getLogger(EnvSecretProvider.class);

    // Guard against leaking critical infrastructure keys or system paths
    private static final Set<String> FORBIDDEN_ENV_VARS = Set.of(
            "PATH", "JAVA_HOME", "HOME", "USER", "PWD", "SHELL"
    );

    @Override
    public String protocol() {
        return "env";
    }

    @Override
    public Optional<String> resolveSecret(String tenantId, SecretUri uri) {
        String varName = uri.path();
        if (FORBIDDEN_ENV_VARS.contains(varName.toUpperCase())) {
            log.warn("Attempt to resolve forbidden environment variable '{}' was blocked", varName);
            return Optional.empty();
        }

        String val = System.getenv(varName);
        if (val != null && !val.isBlank()) {
            return Optional.of(val);
        }
        return Optional.empty();
    }
}

package com.agentplatform.mcp.registry;

import java.util.Map;
import java.util.Objects;

/**
 * Concrete configured deployment of an MCP Definition for a specific team and environment.
 * Examples: ecommerce/prod/stripe-prod or b2b/dev/stripe-sandbox.
 */
public record MCPInstance(
    String instanceName,
    String definitionName,
    String teamGroup,
    String environment, // e.g. dev, staging, prod
    String endpoint,
    String credentialKeyRef,
    Map<String, Object> config
) {
    public MCPInstance {
        Objects.requireNonNull(instanceName, "instanceName must not be null");
        Objects.requireNonNull(definitionName, "definitionName must not be null");
        Objects.requireNonNull(teamGroup, "teamGroup must not be null");
        Objects.requireNonNull(environment, "environment must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(credentialKeyRef, "credentialKeyRef must not be null");
        config = config != null ? Map.copyOf(config) : Map.of();
    }
}

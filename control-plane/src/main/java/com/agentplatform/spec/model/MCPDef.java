package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

/**
 * Definition of a Model Context Protocol (MCP) server integration.
 */
public record MCPDef(
    @NotBlank
    String name,
    
    String scope, // "global", "group", "user"
    String transport, // "stdio", "sse", "http"
    String command,
    String url,
    Map<String, String> env,
    
    @JsonProperty("requiredScopes")
    List<String> requiredScopes,
    
    @JsonProperty("requireApproval")
    boolean requireApproval,

    @JsonProperty("healthCheckPath")
    String healthCheckPath,

    @JsonProperty("requireAuthForHealth")
    boolean requireAuthForHealth
) {
    public MCPDef {
        scope = (scope == null || scope.isBlank()) ? "global" : scope.toLowerCase();
        transport = (transport == null || transport.isBlank()) ? "stdio" : transport.toLowerCase();
        env = env == null ? Map.of() : Map.copyOf(env);
        requiredScopes = requiredScopes == null ? List.of() : List.copyOf(requiredScopes);
        healthCheckPath = (healthCheckPath == null || healthCheckPath.isBlank()) ? "/health" : healthCheckPath;
    }
}

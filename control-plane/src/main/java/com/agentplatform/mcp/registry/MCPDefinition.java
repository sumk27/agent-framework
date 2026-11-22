package com.agentplatform.mcp.registry;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Blueprint / Schema for an MCP Server (e.g. Stripe, GitHub, Slack).
 * Holds tool signatures, parameter JSON schemas, and documentation.
 */
public record MCPDefinition(
    String name,
    String description,
    List<MCPToolSchema> toolSchemas,
    Map<String, Object> metadata
) {
    public MCPDefinition {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(description, "description must not be null");
        toolSchemas = toolSchemas != null ? List.copyOf(toolSchemas) : List.of();
        metadata = metadata != null ? Map.copyOf(metadata) : Map.of();
    }
}

package com.agentplatform.mcp.registry;

import java.util.Map;
import java.util.Objects;

/**
 * Declares the schema and signature of an MCP Tool within a Blueprint.
 */
public record MCPToolSchema(
    String name,
    String description,
    Map<String, Object> inputSchema,
    boolean sensitive
) {
    public MCPToolSchema {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(description, "description must not be null");
        inputSchema = inputSchema != null ? Map.copyOf(inputSchema) : Map.of();
    }
}

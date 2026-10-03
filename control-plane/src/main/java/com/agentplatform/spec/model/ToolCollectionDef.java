package com.agentplatform.spec.model;

import jakarta.validation.Valid;
import java.util.List;

/**
 * Encapsulates all tools (local Python tools and MCP servers) for an agent.
 */
public record ToolCollectionDef(
    List<@Valid LocalToolDef> local,
    List<@Valid MCPDef> mcp
) {
    public ToolCollectionDef {
        local = local == null ? List.of() : List.copyOf(local);
        mcp = mcp == null ? List.of() : List.copyOf(mcp);
    }

    public static ToolCollectionDef empty() {
        return new ToolCollectionDef(List.of(), List.of());
    }
}

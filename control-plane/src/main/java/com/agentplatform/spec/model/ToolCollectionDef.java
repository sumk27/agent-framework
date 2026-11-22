package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;

/**
 * Encapsulates all tools (local Python tools, declarative HTTP/REST tools, MCP servers,
 * and references to shared tools in the central tool catalog) for an agent.
 */
public record ToolCollectionDef(
    @JsonProperty("local") List<@Valid LocalToolDef> local,
    @JsonProperty("mcp") List<@Valid MCPDef> mcp,
    @JsonProperty("http") List<@Valid HttpToolDef> http,
    @JsonProperty("catalog") List<String> catalog
) {
    public ToolCollectionDef(List<@Valid LocalToolDef> local, List<@Valid MCPDef> mcp) {
        this(local, mcp, List.of(), List.of());
    }

    public ToolCollectionDef(List<@Valid LocalToolDef> local, List<@Valid MCPDef> mcp, List<@Valid HttpToolDef> http) {
        this(local, mcp, http, List.of());
    }

    public ToolCollectionDef {
        local = local == null ? List.of() : List.copyOf(local);
        mcp = mcp == null ? List.of() : List.copyOf(mcp);
        http = http == null ? List.of() : List.copyOf(http);
        catalog = catalog == null ? List.of() : List.copyOf(catalog);
    }

    public static ToolCollectionDef empty() {
        return new ToolCollectionDef(List.of(), List.of(), List.of(), List.of());
    }
}


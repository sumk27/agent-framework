package com.agentplatform.skills.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Open Standard Plugin Manifest (plugin.json).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PluginManifest(
    String name,
    String version,
    @Nullable String author,
    @Nullable String description,
    List<String> skills,
    Map<String, Object> mcpServers
) {
    public PluginManifest {
        skills = skills != null ? List.copyOf(skills) : List.of();
        mcpServers = mcpServers != null ? Map.copyOf(mcpServers) : Map.of();
    }
}

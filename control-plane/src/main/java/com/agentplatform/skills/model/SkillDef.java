package com.agentplatform.skills.model;

import com.agentplatform.spec.model.TriggerDef;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Open Standard Skill Definition (compatible with agentskills.io, Claude Code, Gemini Antigravity).
 * Encapsulates domain playbooks, tools, scripts, and runtime guidance.
 */
public record SkillDef(
    String name,
    String description,
    String instructions,
    List<String> tools,
    List<TriggerDef> triggers,
    @Nullable String modelClass,
    Map<String, String> scripts,
    Map<String, String> references,
    List<String> tags,
    String version,
    @Nullable String author,
    @Nullable String pluginName,
    Map<String, Object> parametersSchema
) {
    public SkillDef {
        tools = tools != null ? List.copyOf(tools) : List.of();
        triggers = triggers != null ? List.copyOf(triggers) : List.of();
        scripts = scripts != null ? Map.copyOf(scripts) : Map.of();
        references = references != null ? Map.copyOf(references) : Map.of();
        tags = tags != null ? List.copyOf(tags) : List.of();
        parametersSchema = parametersSchema != null ? Map.copyOf(parametersSchema) : Map.of();
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public Builder toBuilder() {
        return new Builder(name)
            .description(description)
            .instructions(instructions)
            .tools(tools)
            .triggers(triggers)
            .modelClass(modelClass)
            .scripts(scripts)
            .references(references)
            .tags(tags)
            .version(version)
            .author(author)
            .pluginName(pluginName)
            .parametersSchema(parametersSchema);
    }

    public static class Builder {
        private final String name;
        private String description = "";
        private String instructions = "";
        private List<String> tools = List.of();
        private List<TriggerDef> triggers = List.of();
        private @Nullable String modelClass;
        private Map<String, String> scripts = Map.of();
        private Map<String, String> references = Map.of();
        private List<String> tags = List.of();
        private String version = "1.0.0";
        private @Nullable String author;
        private @Nullable String pluginName;
        private Map<String, Object> parametersSchema = Map.of();

        public Builder(String name) {
            this.name = name;
        }

        public Builder description(String description) { this.description = description; return this; }
        public Builder instructions(String instructions) { this.instructions = instructions; return this; }
        public Builder tools(List<String> tools) { this.tools = tools; return this; }
        public Builder triggers(List<TriggerDef> triggers) { this.triggers = triggers; return this; }
        public Builder modelClass(@Nullable String modelClass) { this.modelClass = modelClass; return this; }
        public Builder scripts(Map<String, String> scripts) { this.scripts = scripts; return this; }
        public Builder references(Map<String, String> references) { this.references = references; return this; }
        public Builder tags(List<String> tags) { this.tags = tags; return this; }
        public Builder version(String version) { this.version = version; return this; }
        public Builder author(@Nullable String author) { this.author = author; return this; }
        public Builder pluginName(@Nullable String pluginName) { this.pluginName = pluginName; return this; }
        public Builder parametersSchema(Map<String, Object> parametersSchema) { this.parametersSchema = parametersSchema; return this; }

        public SkillDef build() {
            return new SkillDef(
                name, description, instructions, tools, triggers, modelClass,
                scripts, references, tags, version, author, pluginName, parametersSchema
            );
        }
    }
}

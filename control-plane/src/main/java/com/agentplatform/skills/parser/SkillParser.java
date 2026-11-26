package com.agentplatform.skills.parser;

import com.agentplatform.skills.model.PluginManifest;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.spec.model.TriggerDef;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Parses and serializes Open Standard Skill definitions (SKILL.md) and Plugin manifests (plugin.json).
 */
public final class SkillParser {

    private static final ObjectMapper YAML_MAPPER = new ObjectMapper(
        new YAMLFactory().disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
    ).configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private SkillParser() {}

    /**
     * Parse SKILL.md content string containing optional YAML frontmatter and Markdown instructions.
     */
    public static SkillDef parseSkillMarkdown(String content, @Nullable String fallbackName) {
        String trimmed = content.stripLeading();
        if (trimmed.startsWith("---")) {
            int secondMarker = findClosingFrontmatter(trimmed);
            if (secondMarker != -1) {
                String frontmatterRaw = trimmed.substring(3, secondMarker).trim();
                String body = trimmed.substring(secondMarker + 3).stripLeading();
                if (body.startsWith("\n")) {
                    body = body.substring(1).stripLeading();
                } else if (body.startsWith("\r\n")) {
                    body = body.substring(2).stripLeading();
                }

                return parseFrontmatterAndBody(frontmatterRaw, body, fallbackName);
            }
        }

        // No frontmatter present - entire content is instructions
        String name = fallbackName != null ? fallbackName : "unnamed-skill";
        String description = extractDescriptionFromMarkdown(trimmed);
        return SkillDef.builder(name)
            .description(description)
            .instructions(trimmed)
            .build();
    }

    /**
     * Parses a complete skill directory containing SKILL.md and optional scripts/ and references/ folders.
     */
    public static SkillDef parseSkillDirectory(Path skillDir) throws IOException {
        Path skillMd = skillDir.resolve("SKILL.md");
        if (!Files.exists(skillMd)) {
            throw new IllegalArgumentException("Directory does not contain a SKILL.md: " + skillDir);
        }

        String fallbackName = skillDir.getFileName().toString();
        String content = Files.readString(skillMd);
        SkillDef baseSkill = parseSkillMarkdown(content, fallbackName);

        Map<String, String> scripts = loadSubdirectoryFiles(skillDir.resolve("scripts"));
        Map<String, String> references = loadSubdirectoryFiles(skillDir.resolve("references"));

        return baseSkill.toBuilder()
            .scripts(scripts)
            .references(references)
            .build();
    }

    /**
     * Parses a plugin.json or plugin.yaml manifest.
     */
    public static PluginManifest parsePluginManifest(String manifestContent) throws IOException {
        String trimmed = manifestContent.trim();
        if (trimmed.startsWith("{")) {
            return JSON_MAPPER.readValue(trimmed, PluginManifest.class);
        }
        return YAML_MAPPER.readValue(trimmed, PluginManifest.class);
    }

    /**
     * Renders a SkillDef into standard SKILL.md format with YAML frontmatter.
     */
    public static String renderSkillMarkdown(SkillDef skill) {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("name: ").append(skill.name()).append("\n");
        sb.append("description: >-\n  ").append(skill.description().replace("\n", "\n  ")).append("\n");
        if (!skill.version().isEmpty()) {
            sb.append("version: \"").append(skill.version()).append("\"\n");
        }
        if (skill.author() != null) {
            sb.append("author: \"").append(skill.author()).append("\"\n");
        }
        if (skill.modelClass() != null) {
            sb.append("modelClass: \"").append(skill.modelClass()).append("\"\n");
        }
        if (!skill.tools().isEmpty()) {
            sb.append("tools:\n");
            for (String t : skill.tools()) {
                sb.append("  - ").append(t).append("\n");
            }
        }
        if (!skill.tags().isEmpty()) {
            sb.append("tags:\n");
            for (String tag : skill.tags()) {
                sb.append("  - ").append(tag).append("\n");
            }
        }
        sb.append("---\n\n");
        sb.append(skill.instructions().trim()).append("\n");
        return sb.toString();
    }

    private static SkillDef parseFrontmatterAndBody(String frontmatterRaw, String body, @Nullable String fallbackName) {
        try {
            JsonNode root = YAML_MAPPER.readTree(frontmatterRaw);
            String name = root.hasNonNull("name") ? root.get("name").asText() : (fallbackName != null ? fallbackName : "unnamed-skill");
            String description = root.hasNonNull("description") ? root.get("description").asText() : extractDescriptionFromMarkdown(body);
            String version = root.hasNonNull("version") ? root.get("version").asText() : "1.0.0";
            String author = root.hasNonNull("author") ? root.get("author").asText() : null;
            String modelClass = root.hasNonNull("modelClass") ? root.get("modelClass").asText() : null;

            List<String> tools = new ArrayList<>();
            if (root.has("tools") && root.get("tools").isArray()) {
                for (JsonNode t : root.get("tools")) {
                    tools.add(t.asText());
                }
            }

            List<String> tags = new ArrayList<>();
            if (root.has("tags") && root.get("tags").isArray()) {
                for (JsonNode t : root.get("tags")) {
                    tags.add(t.asText());
                }
            }

            List<TriggerDef> triggers = new ArrayList<>();
            if (root.has("triggers") && root.get("triggers").isArray()) {
                triggers = YAML_MAPPER.convertValue(root.get("triggers"), new TypeReference<List<TriggerDef>>() {});
            }

            Map<String, Object> parametersSchema = Map.of();
            if (root.has("parameters") && root.get("parameters").isObject()) {
                parametersSchema = YAML_MAPPER.convertValue(root.get("parameters"), new TypeReference<Map<String, Object>>() {});
            }

            return SkillDef.builder(name)
                .description(description)
                .instructions(body)
                .tools(tools)
                .tags(tags)
                .triggers(triggers)
                .version(version)
                .author(author)
                .modelClass(modelClass)
                .parametersSchema(parametersSchema)
                .build();
        } catch (IOException e) {
            // Fallback if YAML frontmatter failed parsing
            String name = fallbackName != null ? fallbackName : "unnamed-skill";
            return SkillDef.builder(name)
                .description(extractDescriptionFromMarkdown(body))
                .instructions(body)
                .build();
        }
    }

    private static int findClosingFrontmatter(String text) {
        int idx = 3;
        while (idx < text.length()) {
            int candidate = text.indexOf("---", idx);
            if (candidate == -1) return -1;
            char prev = text.charAt(candidate - 1);
            if (prev == '\n' || prev == '\r') {
                return candidate;
            }
            idx = candidate + 3;
        }
        return -1;
    }

    private static String extractDescriptionFromMarkdown(String markdown) {
        for (String line : markdown.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("# ")) {
                return trimmed.substring(2).trim();
            }
        }
        return "Autonomous Skill Playbook";
    }

    private static Map<String, String> loadSubdirectoryFiles(Path dir) throws IOException {
        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        try (var stream = Files.list(dir)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                result.put(file.getFileName().toString(), Files.readString(file));
            }
        }
        return result;
    }
}

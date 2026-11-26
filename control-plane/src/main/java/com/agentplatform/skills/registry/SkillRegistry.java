package com.agentplatform.skills.registry;

import com.agentplatform.skills.model.PluginManifest;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.parser.SkillParser;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory index and discovery engine for Open Standard Skills and Plugins.
 */
public class SkillRegistry {

    private static final Logger log = LoggerFactory.getLogger(SkillRegistry.class);

    private final ConcurrentMap<String, SkillDef> skills = new ConcurrentHashMap<>();

    public SkillRegistry() {
        seedStandardBuiltinSkills();
    }

    public void registerSkill(SkillDef skill) {
        skills.put(skill.name().toLowerCase(Locale.ROOT), skill);
        log.info("Registered skill [{}] (plugin: {}, version: {})", skill.name(), skill.pluginName(), skill.version());
    }

    public Optional<SkillDef> getSkill(String name) {
        return Optional.ofNullable(skills.get(name.toLowerCase(Locale.ROOT)));
    }

    public List<SkillDef> listSkills() {
        return skills.values().stream()
            .sorted(Comparator.comparing(SkillDef::name))
            .toList();
    }

    /**
     * Search skills by keyword match against name, description, tags, and tools.
     */
    public List<SkillDef> searchSkills(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return listSkills();
        }
        String q = query.toLowerCase(Locale.ROOT).trim();
        return skills.values().stream()
            .filter(s -> matchesQuery(s, q))
            .sorted(Comparator.comparing((SkillDef s) -> scoreMatch(s, q)).reversed())
            .toList();
    }

    /**
     * Scans a directory for any SKILL.md files or plugin subdirectories and registers them.
     */
    public int loadFromDirectory(Path rootDir) {
        if (!Files.exists(rootDir) || !Files.isDirectory(rootDir)) {
            return 0;
        }

        int count = 0;
        try (var stream = Files.walk(rootDir, 4)) {
            List<Path> skillFiles = stream
                .filter(p -> p.getFileName().toString().equalsIgnoreCase("SKILL.md"))
                .toList();

            for (Path skillMd : skillFiles) {
                try {
                    Path parent = skillMd.getParent();
                    SkillDef skill = SkillParser.parseSkillDirectory(parent);
                    registerSkill(skill);
                    count++;
                } catch (Exception e) {
                    log.warn("Failed to load skill from {}: {}", skillMd, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.error("Error scanning skill directory {}: {}", rootDir, e.getMessage());
        }
        return count;
    }

    /**
     * Loads a plugin directory containing plugin.json and a skills/ folder.
     */
    public int loadPlugin(Path pluginDir) throws IOException {
        Path manifestPath = pluginDir.resolve("plugin.json");
        PluginManifest manifest = null;
        if (Files.exists(manifestPath)) {
            manifest = SkillParser.parsePluginManifest(Files.readString(manifestPath));
        }

        Path skillsDir = pluginDir.resolve("skills");
        if (!Files.exists(skillsDir) || !Files.isDirectory(skillsDir)) {
            return 0;
        }

        int count = 0;
        try (var stream = Files.list(skillsDir)) {
            for (Path subDir : stream.filter(Files::isDirectory).toList()) {
                Path skillMd = subDir.resolve("SKILL.md");
                if (Files.exists(skillMd)) {
                    SkillDef skill = SkillParser.parseSkillDirectory(subDir);
                    if (manifest != null) {
                        skill = skill.toBuilder()
                            .pluginName(manifest.name())
                            .author(skill.author() != null ? skill.author() : manifest.author())
                            .build();
                    }
                    registerSkill(skill);
                    count++;
                }
            }
        }
        return count;
    }

    private boolean matchesQuery(SkillDef s, String q) {
        if (s.name().toLowerCase(Locale.ROOT).contains(q)) return true;
        if (s.description().toLowerCase(Locale.ROOT).contains(q)) return true;
        if (s.tags().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(q))) return true;
        if (s.tools().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(q))) return true;
        return false;
    }

    private int scoreMatch(SkillDef s, String q) {
        int score = 0;
        String name = s.name().toLowerCase(Locale.ROOT);
        if (name.equals(q)) score += 100;
        else if (name.startsWith(q)) score += 50;
        else if (name.contains(q)) score += 20;

        if (s.tags().stream().anyMatch(t -> t.equalsIgnoreCase(q))) score += 30;
        if (s.description().toLowerCase(Locale.ROOT).contains(q)) score += 10;
        return score;
    }

    private void seedStandardBuiltinSkills() {
        registerSkill(SkillDef.builder("test-driven-development")
            .description("Drives development with tests using the red-green-refactor loop. Use when implementing any logic or fixing bugs.")
            .instructions("""
                # Test-Driven Development (TDD) Playbook
                ## Invariants
                1. Write failing tests first before writing any implementation code (RED).
                2. Write the minimum implementation code required to make tests pass (GREEN).
                3. Refactor with zero regression, enforcing strict type safety and quality gates (REFACTOR).
                4. Never delete or ignore failing assertions to force green status.
                """)
            .tools(List.of("maven_test", "gradle_test", "junit_runner"))
            .tags(List.of("testing", "quality", "tdd"))
            .version("1.0.0")
            .author("Google Deepmind / Open Standard")
            .build());

        registerSkill(SkillDef.builder("postgres-best-practices")
            .description("Best practices and guidelines for working with PostgreSQL. Covers schema design, zero-lock migrations, and query tuning.")
            .instructions("""
                # PostgreSQL Best Practices Playbook
                ## Invariants
                1. Always use zero-lock DDL migrations (e.g. CREATE INDEX CONCURRENTLY, expand-and-contract for column drops).
                2. Every foreign key must have an accompanying B-Tree index to avoid full table locks on cascading operations.
                3. Set explicit statement_timeout on all analytical or batch operations.
                4. Use parameterized queries strictly to prevent SQL injection.
                """)
            .tools(List.of("postgres_query", "explain_analyze"))
            .tags(List.of("database", "postgres", "sql"))
            .version("1.0.0")
            .author("Google Deepmind / Open Standard")
            .build());

        registerSkill(SkillDef.builder("git-workflow-and-versioning")
            .description("Structures git workflow practices: clean atomic commits, maker-checker reviews, and semantic version bumps.")
            .instructions("""
                # Git Workflow Playbook
                ## Invariants
                1. Every commit must be atomic, focused on a single change with passing build and tests.
                2. Strictly follow Conventional Commits (feat:, fix:, refactor:, test:, chore:).
                3. All production branch promotions must pass through Maker-Checker verification.
                """)
            .tools(List.of("git_status", "git_commit", "git_diff"))
            .tags(List.of("git", "vcs", "ci-cd"))
            .version("1.0.0")
            .author("Google Deepmind / Open Standard")
            .build());
    }
}

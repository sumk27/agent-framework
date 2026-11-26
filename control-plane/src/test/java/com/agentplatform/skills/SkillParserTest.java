package com.agentplatform.skills;

import com.agentplatform.skills.model.PluginManifest;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.parser.SkillParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SkillParserTest {

    @Test
    @DisplayName("Parse standard SKILL.md with YAML frontmatter")
    void testParseSkillWithFrontmatter() {
        String skillMd = """
            ---
            name: test-driven-development
            description: Drives development with tests using the red-green-refactor loop.
            tools:
              - bash
              - junit_runner
            tags:
              - testing
              - tdd
            version: "1.2.0"
            author: "Open Standard"
            modelClass: "REASONING_HEAVY"
            ---
            
            # TDD Playbook
            1. Write failing test.
            2. Make test pass.
            3. Refactor.
            """;

        SkillDef skill = SkillParser.parseSkillMarkdown(skillMd, "fallback-name");

        assertThat(skill.name()).isEqualTo("test-driven-development");
        assertThat(skill.description()).isEqualTo("Drives development with tests using the red-green-refactor loop.");
        assertThat(skill.tools()).containsExactly("bash", "junit_runner");
        assertThat(skill.tags()).containsExactly("testing", "tdd");
        assertThat(skill.version()).isEqualTo("1.2.0");
        assertThat(skill.author()).isEqualTo("Open Standard");
        assertThat(skill.modelClass()).isEqualTo("REASONING_HEAVY");
        assertThat(skill.instructions()).contains("Write failing test.");
    }

    @Test
    @DisplayName("Parse raw Markdown SKILL.md without frontmatter")
    void testParseRawMarkdownWithoutFrontmatter() {
        String skillMd = """
            # Database Optimization Playbook
            
            Always use B-Tree indexes on foreign keys.
            """;

        SkillDef skill = SkillParser.parseSkillMarkdown(skillMd, "db-optimization");

        assertThat(skill.name()).isEqualTo("db-optimization");
        assertThat(skill.description()).isEqualTo("Database Optimization Playbook");
        assertThat(skill.instructions()).contains("Always use B-Tree indexes");
        assertThat(skill.tools()).isEmpty();
    }

    @Test
    @DisplayName("Parse full skill directory with scripts/ and references/")
    void testParseSkillDirectory(@TempDir Path tempDir) throws IOException {
        Path skillDir = tempDir.resolve("code-audit");
        Files.createDirectories(skillDir);
        Files.createDirectories(skillDir.resolve("scripts"));
        Files.createDirectories(skillDir.resolve("references"));

        Files.writeString(skillDir.resolve("SKILL.md"), """
            ---
            name: code-audit
            description: Audits code for vulnerabilities.
            tools:
              - bandit
            ---
            # Code Audit Instructions
            """);

        Files.writeString(skillDir.resolve("scripts/scanner.py"), "print('scanning')");
        Files.writeString(skillDir.resolve("references/cwe_rules.md"), "CWE-89: SQL Injection");

        SkillDef skill = SkillParser.parseSkillDirectory(skillDir);

        assertThat(skill.name()).isEqualTo("code-audit");
        assertThat(skill.scripts()).containsKey("scanner.py");
        assertThat(skill.scripts().get("scanner.py")).isEqualTo("print('scanning')");
        assertThat(skill.references()).containsKey("cwe_rules.md");
        assertThat(skill.references().get("cwe_rules.md")).contains("CWE-89");
    }

    @Test
    @DisplayName("Render SkillDef back to SKILL.md format")
    void testRenderSkillMarkdown() {
        SkillDef skill = SkillDef.builder("postgres-best-practices")
            .description("Best practices for PostgreSQL")
            .instructions("# Rules\n1. Always index foreign keys.")
            .tools(List.of("psql"))
            .tags(List.of("sql", "db"))
            .version("2.0.0")
            .build();

        String rendered = SkillParser.renderSkillMarkdown(skill);

        assertThat(rendered).startsWith("---\n");
        assertThat(rendered).contains("name: postgres-best-practices");
        assertThat(rendered).contains("version: \"2.0.0\"");
        assertThat(rendered).contains("tools:\n  - psql");
        assertThat(rendered).contains("# Rules\n1. Always index foreign keys.");

        SkillDef reparsed = SkillParser.parseSkillMarkdown(rendered, null);
        assertThat(reparsed.name()).isEqualTo(skill.name());
        assertThat(reparsed.tools()).isEqualTo(skill.tools());
        assertThat(reparsed.instructions().trim()).isEqualTo(skill.instructions().trim());
    }

    @Test
    @DisplayName("Parse plugin.json manifest")
    void testParsePluginManifest() throws IOException {
        String json = """
            {
              "name": "developer-skills",
              "version": "1.0.0",
              "author": "Addy Osmani",
              "description": "Essential agent skills",
              "skills": ["tdd", "git-workflow"]
            }
            """;

        PluginManifest manifest = SkillParser.parsePluginManifest(json);

        assertThat(manifest.name()).isEqualTo("developer-skills");
        assertThat(manifest.version()).isEqualTo("1.0.0");
        assertThat(manifest.author()).isEqualTo("Addy Osmani");
        assertThat(manifest.skills()).containsExactly("tdd", "git-workflow");
    }
}

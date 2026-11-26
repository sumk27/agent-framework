package com.agentplatform.skills;

import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.registry.SkillRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SkillRegistryTest {

    private SkillRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new SkillRegistry();
    }

    @Test
    @DisplayName("Registry initializes with standard built-in skills")
    void testStandardBuiltinSkills() {
        Optional<SkillDef> tdd = registry.getSkill("test-driven-development");
        assertThat(tdd).isPresent();
        assertThat(tdd.get().tools()).contains("junit_runner");

        Optional<SkillDef> pg = registry.getSkill("postgres-best-practices");
        assertThat(pg).isPresent();
        assertThat(pg.get().instructions()).contains("zero-lock DDL");

        Optional<SkillDef> git = registry.getSkill("git-workflow-and-versioning");
        assertThat(git).isPresent();
        assertThat(git.get().tags()).contains("git");
    }

    @Test
    @DisplayName("Search skills by keyword and tags with relevance ranking")
    void testSearchSkills() {
        List<SkillDef> tddMatches = registry.searchSkills("tdd");
        assertThat(tddMatches).isNotEmpty();
        assertThat(tddMatches.get(0).name()).isEqualTo("test-driven-development");

        List<SkillDef> pgMatches = registry.searchSkills("postgres");
        assertThat(pgMatches).isNotEmpty();
        assertThat(pgMatches.get(0).name()).isEqualTo("postgres-best-practices");

        List<SkillDef> allSkills = registry.searchSkills(null);
        assertThat(allSkills.size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("Register custom skill and retrieve case-insensitively")
    void testRegisterCustomSkill() {
        SkillDef custom = SkillDef.builder("aws-sqs-dlq")
            .description("Dead letter queue patterns for AWS SQS")
            .instructions("Configure redrive policy with maxReceiveCount=3")
            .tools(List.of("aws_sqs"))
            .tags(List.of("aws", "messaging"))
            .build();

        registry.registerSkill(custom);

        assertThat(registry.getSkill("aws-sqs-dlq")).isPresent();
        assertThat(registry.getSkill("AWS-SQS-DLQ")).isPresent();
        assertThat(registry.searchSkills("dlq")).contains(custom);
    }

    @Test
    @DisplayName("Load plugin directory with plugin.json and skills/")
    void testLoadPluginDirectory(@TempDir Path tempDir) throws IOException {
        Path pluginDir = tempDir.resolve("my-plugin");
        Path skillsDir = pluginDir.resolve("skills/docker-build");
        Files.createDirectories(skillsDir);

        Files.writeString(pluginDir.resolve("plugin.json"), """
            {
              "name": "devops-pack",
              "version": "2.1.0",
              "author": "CloudOps Team"
            }
            """);

        Files.writeString(skillsDir.resolve("SKILL.md"), """
            ---
            name: docker-build
            description: Multi-stage Docker builds.
            tools: ["docker"]
            ---
            # Docker Best Practices
            """);

        int loaded = registry.loadPlugin(pluginDir);
        assertThat(loaded).isEqualTo(1);

        Optional<SkillDef> skill = registry.getSkill("docker-build");
        assertThat(skill).isPresent();
        assertThat(skill.get().pluginName()).isEqualTo("devops-pack");
        assertThat(skill.get().author()).isEqualTo("CloudOps Team");
    }
}

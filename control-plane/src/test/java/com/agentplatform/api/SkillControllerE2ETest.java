package com.agentplatform.api;

import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.skills.compiler.SkillAgentCompiler;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.registry.SkillRegistry;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SkillControllerE2ETest {

    private SkillRegistry skillRegistry;
    private SkillAgentCompiler compiler;
    private InMemoryStorage storage;
    private SkillController controller;

    @BeforeEach
    void setUp() {
        skillRegistry = new SkillRegistry();
        compiler = new SkillAgentCompiler();
        storage = new InMemoryStorage();
        controller = new SkillController(skillRegistry, compiler, storage);
    }

    @Test
    @DisplayName("GET /v1/skills lists built-in skills and filters by query")
    void testListAndSearchSkills() {
        List<SkillDef> all = controller.listSkills(null);
        assertThat(all.size()).isGreaterThanOrEqualTo(3);

        List<SkillDef> filtered = controller.listSkills("tdd");
        assertThat(filtered).hasSize(1);
        assertThat(filtered.get(0).name()).isEqualTo("test-driven-development");
    }

    @Test
    @DisplayName("GET /v1/skills/{name} and GET /v1/skills/{name}/raw return skill and markdown")
    void testGetSkillAndRawMarkdown() {
        ResponseEntity<SkillDef> resp = controller.getSkill("postgres-best-practices");
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().name()).isEqualTo("postgres-best-practices");

        ResponseEntity<String> rawResp = controller.getSkillMarkdown("postgres-best-practices");
        assertThat(rawResp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(rawResp.getBody()).contains("---");
        assertThat(rawResp.getBody()).contains("name: postgres-best-practices");
        assertThat(rawResp.getBody()).contains("zero-lock DDL");
    }

    @Test
    @DisplayName("POST /v1/skills/import imports new SKILL.md into registry")
    void testImportSkill() {
        String newSkillMd = """
            ---
            name: graphql-api-design
            description: Schema-first GraphQL API design.
            tools: ["graphql_linter"]
            ---
            # GraphQL API Design Playbook
            """;

        SkillController.ImportSkillRequest req = new SkillController.ImportSkillRequest(
            newSkillMd, "graphql-api-design", "api-tools"
        );

        ResponseEntity<SkillDef> resp = controller.importSkill(req);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().name()).isEqualTo("graphql-api-design");
        assertThat(resp.getBody().pluginName()).isEqualTo("api-tools");

        assertThat(skillRegistry.getSkill("graphql-api-design")).isPresent();
    }

    @Test
    @DisplayName("POST /v1/skills/{name}/promote compiles skill into active AgentSpec and saves to repo")
    void testPromoteSkillToAgent() {
        ResponseEntity<AgentSpec> resp = controller.promoteSkillToAgent(
            "test-driven-development", "default-tenant", null
        );

        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        AgentSpec agent = resp.getBody();
        assertThat(agent).isNotNull();
        assertThat(agent.metadata().name()).isEqualTo("test-driven-development");
        assertThat(agent.skills()).contains("test-driven-development");

        // Verify it was persisted to AgentRepository
        assertThat(storage.getSpec("default-tenant", "test-driven-development", "1.0.0")).isPresent();
    }

    @Test
    @DisplayName("GET /v1/skills/export-agent/{agentName} exports AgentSpec as SKILL.md")
    void testExportAgentToSkill() {
        AgentSpec agent = AgentSpec.builder(new MetadataDef(
            "sre-agent", "1.0.0", null, "prod", "infra", "SRE cluster auditor", List.of()
        ))
        .instructions("Inspect pod metrics and auto-heal cluster.")
        .build();

        storage.saveSpec("default-tenant", agent);

        ResponseEntity<String> resp = controller.exportAgentToSkill("sre-agent", "default-tenant", "1.0.0");
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp.getBody()).contains("name: sre-agent");
        assertThat(resp.getBody()).contains("Inspect pod metrics");
    }
}

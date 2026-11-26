package com.agentplatform.skills;

import com.agentplatform.skills.compiler.SkillAgentCompiler;
import com.agentplatform.skills.model.AgentCompilationOptions;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.SinkDef;
import com.agentplatform.spec.model.StepDef;
import com.agentplatform.spec.model.TriggerDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SkillAgentCompilerTest {

    private final SkillAgentCompiler compiler = new SkillAgentCompiler();

    @Test
    @DisplayName("Mode 2: Compile SkillDef to autonomous AgentSpec")
    void testCompileSkillToAgent() {
        SkillDef skill = SkillDef.builder("pull-request-security-guard")
            .description("Scans GitHub pull requests for secrets and AST vulnerabilities")
            .instructions("Run AST scanner. If violations detected, fail check run.")
            .tools(List.of("ast_scanner", "github_status"))
            .triggers(List.of(
                new TriggerDef("webhook", true, null, null, null, null, null, "$.action == 'opened'", "$.pr.id", Map.of("prompt", "$.pr.diff_url"))
            ))
            .scripts(Map.of("run_ast.py", "def scan(): return True"))
            .references(Map.of("owasp_top_10.md", "A1: Broken Access Control"))
            .tags(List.of("security", "ci-cd"))
            .version("1.5.0")
            .author("SecOps")
            .build();

        AgentCompilationOptions options = new AgentCompilationOptions(
            "prod",
            "security-team",
            "anthropic",
            "claude-3-7-sonnet",
            0.1,
            3000,
            List.of(),
            List.of(SinkDef.kafka("security.alerts", null, null, Map.of("status", "{{context.status}}"))),
            "tool_calling"
        );

        AgentSpec agent = compiler.compileToAgent(skill, options);

        assertThat(agent.metadata().name()).isEqualTo("pull-request-security-guard");
        assertThat(agent.metadata().version()).isEqualTo("1.5.0");
        assertThat(agent.metadata().author()).isEqualTo("SecOps");
        assertThat(agent.metadata().environment()).isEqualTo("prod");
        assertThat(agent.rbac().ownerGroup()).isEqualTo("security-team");
        assertThat(agent.instructions()).contains("Run AST scanner");
        assertThat(agent.instructions()).contains("## References & Rulebooks");
        assertThat(agent.instructions()).contains("A1: Broken Access Control");

        // Model Class
        assertThat(agent.modelClasses()).containsKey("DEFAULT");
        assertThat(agent.modelClasses().get("DEFAULT").provider()).isEqualTo("anthropic");
        assertThat(agent.modelClasses().get("DEFAULT").modelName()).isEqualTo("claude-3-7-sonnet");

        // Tools generated from script
        assertThat(agent.tools().local()).hasSize(1);
        LocalToolDef localTool = agent.tools().local().get(0);
        assertThat(localTool.name()).isEqualTo("run_ast_py");
        assertThat(localTool.inlineCode()).isEqualTo("def scan(): return True");

        // Execution Step
        assertThat(agent.steps()).hasSize(1);
        StepDef step = agent.steps().get(0);
        assertThat(step.id()).isEqualTo("execute_pull_request_security_guard");
        assertThat(step.tools()).contains("ast_scanner", "github_status", "run_ast_py");

        // Triggers and Sinks
        assertThat(agent.triggers()).hasSize(1);
        assertThat(agent.triggers().get(0).type()).isEqualTo("webhook");
        assertThat(agent.sinks()).hasSize(1);
        assertThat(agent.sinks().get(0).topic()).isEqualTo("security.alerts");

        // Tracked Skills
        assertThat(agent.skills()).containsExactly("pull-request-security-guard");
    }

    @Test
    @DisplayName("Mode 2 (Reverse): Export AgentSpec back to standard SkillDef and SKILL.md")
    void testExportAgentToSkill() {
        AgentSpec agent = AgentSpec.builder(new com.agentplatform.spec.model.MetadataDef(
            "devops-incident-bot", "2.0.0", null, "prod", "sre-core", "Autonomous cluster recovery", List.of("sre", "k8s")
        ))
        .instructions("Diagnose pod crash loops and restart deployment.")
        .tools(new com.agentplatform.spec.model.ToolCollectionDef(
            List.of(new LocalToolDef("kubectl_restart", null, "def restart(): pass", "Restarts deployment", Map.of(), false, 30, null)),
            List.of(),
            List.of(),
            List.of("read_k8s_logs")
        ))
        .steps(List.of(
            StepDef.builder("triage").modelClass("DEFAULT").systemPrompt("Triage").tools(List.of("read_k8s_logs")).build()
        ))
        .triggers(List.of(TriggerDef.sqs("https://sqs/alerts", 30, "$.id")))
        .build();

        SkillDef exportedSkill = compiler.exportToSkill(agent);

        assertThat(exportedSkill.name()).isEqualTo("devops-incident-bot");
        assertThat(exportedSkill.description()).isEqualTo("Autonomous cluster recovery");
        assertThat(exportedSkill.version()).isEqualTo("2.0.0");
        assertThat(exportedSkill.author()).isEqualTo("sre-core");
        assertThat(exportedSkill.tools()).contains("kubectl_restart", "read_k8s_logs");
        assertThat(exportedSkill.scripts()).containsKey("kubectl_restart.py");
        assertThat(exportedSkill.triggers()).hasSize(1);

        String markdown = compiler.exportToSkillMarkdown(agent);
        assertThat(markdown).startsWith("---\n");
        assertThat(markdown).contains("name: devops-incident-bot");
        assertThat(markdown).contains("Diagnose pod crash loops");
    }
}

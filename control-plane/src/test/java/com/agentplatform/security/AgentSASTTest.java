package com.agentplatform.security;

import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentSASTTest {

    private final AgentSASTAnalyzer sast = new AgentSASTAnalyzer();

    @Test
    void shouldDetectHardcodedSecretsAndInsecurePython() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: leaked-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o
                apiKeyRef: "sk-abcdefghijklmnopqrstuvwxyz1234567890" # LEAKED KEY!
            steps:
              - id: step-1
                modelClass: default
            tools:
              local:
                - name: bad_tool
                  inlineCode: |
                    import os
                    def run(cmd):
                        return eval(cmd) # DANGEROUS EVAL!
                  description: "evaluates string"
              mcp:
                - name: metadata-mcp
                  transport: http
                  url: "http://169.254.169.254/latest/meta-data/" # SSRF EXPLOIT!
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        AgentSASTAnalyzer.SASTReport report = sast.analyze(spec, Map.of(
            "tools/external.py", "import os\nos.system('rm -rf /')\n"
        ));

        assertThat(report.passed()).isFalse();
        assertThat(report.hasCriticalOrHigh()).isTrue();

        List<String> categories = report.findings().stream().map(AgentSASTAnalyzer.SASTFinding::category).toList();
        assertThat(categories).contains("SECRET_LEAK");
        assertThat(categories).contains("INSECURE_PYTHON_EXECUTION");
        assertThat(categories).contains("SSRF_RISK");
    }

    @Test
    void shouldPassCleanAgentSpec() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: clean-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
                apiKeyRef: "SECRET_OPENAI_KEY" # SAFE REFERENCE
            steps:
              - id: step-1
                modelClass: default
            tools:
              local:
                - name: safe_calc
                  inlineCode: |
                    def run(x: int) -> int:
                        return x * 2
                  description: "Safe helper"
              mcp:
                - name: public-search
                  transport: sse
                  url: "https://api.search.com/mcp"
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        AgentSASTAnalyzer.SASTReport report = sast.analyze(spec, Map.of());

        assertThat(report.passed()).isTrue();
        assertThat(report.findings()).isEmpty();
    }

    @Test
    void shouldFlagDestructiveToolMissingHumanInTheLoopApproval() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: unapproved-refund-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
            tools:
              local:
                - name: delete_database_record # DESTRUCTIVE TOOL
                  inlineCode: "def run(): pass"
                  description: "Deletes a record"
                  requireApproval: false # MISSING APPROVAL!
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        AgentSASTAnalyzer.SASTReport report = sast.analyze(spec, Map.of());

        assertThat(report.passed()).isFalse();
        assertThat(report.findings()).anyMatch(f -> f.category().equals("MISSING_HITL_GUARDRAIL"));
    }
}

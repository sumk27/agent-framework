package com.agentplatform.spec;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.cir.CIRNormalizer;
import com.agentplatform.spec.bundle.BundleManager;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import com.agentplatform.spec.parser.SpecValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpecParserTest {

    @Test
    void shouldParseMinimalSpec() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: test-agent
              version: "1.0.0"
              environment: dev
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        assertThat(spec.metadata().name()).isEqualTo("test-agent");
        assertThat(spec.metadata().version()).isEqualTo("1.0.0");
        assertThat(spec.modelClasses()).containsKey("default");
        assertThat(spec.steps()).hasSize(1);
    }

    @Test
    void shouldParseFullEnterpriseSpecWithCustomPythonToolsAndMCPs() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: customer-support-agent
              version: "1.2.0"
              baseVersion: "1.1.0"
              environment: prod
              author: "alice@company.com"
              description: "Tier-1 Support Agent"
            rbac:
              ownerGroup: "support-team"
              allowedGroups: ["support-team", "leads"]
              allowedUsers: ["alice@company.com"]
              requireApprovalToDeploy: true
            modelClasses:
              FAST_CHEAP:
                provider: openai
                modelName: gpt-4o-mini
                temperature: 0.1
              REASONING_HEAVY:
                provider: anthropic
                modelName: claude-3-7-sonnet
                temperature: 0.2
            steps:
              - id: triage
                modelClass: FAST_CHEAP
                tools: ["calculate_refund"]
              - id: deep_solve
                modelClass: REASONING_HEAVY
                tools: ["zendesk-mcp", "brave-search"]
            caching:
              enabled: true
              strategy: exact_prefix
              ttlSeconds: 7200
            compaction:
              enabled: true
              strategy: rolling_summary
              maxTurns: 8
              targetTokens: 3000
              summaryModelClass: FAST_CHEAP
              immutableAnchors:
                - "Do not provide internal database credentials."
            tools:
              local:
                - name: calculate_refund
                  entrypoint: "tools/refund.py:calculate_refund"
                  description: "Calculates refund eligibility"
                  requireApproval: false
                - name: inline_calc
                  inlineCode: |
                    def run(x: int) -> int:
                        return x * 2
                  description: "Inline helper"
              mcp:
                - name: zendesk-mcp
                  scope: group
                  transport: sse
                  url: "https://mcp.zendesk.internal"
                  requiredScopes: ["tickets:read", "tickets:write"]
                - name: brave-search
                  scope: global
                  transport: stdio
                  command: "npx -y @modelcontextprotocol/server-brave-search"
            verification:
              preDeployTests:
                - testId: test_refund
                  inputPrompt: "What is refund for order #123?"
                  expectedToolCalls: ["calculate_refund"]
                  expectedOutputContains: "refund"
                  maxSteps: 3
                  maxCostUsd: 0.05
            telemetry:
              enabled: true
              exporters: ["otel", "prometheus"]
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        assertThat(spec.metadata().name()).isEqualTo("customer-support-agent");
        assertThat(spec.rbac().ownerGroup()).isEqualTo("support-team");
        assertThat(spec.modelClasses()).containsKeys("FAST_CHEAP", "REASONING_HEAVY");
        assertThat(spec.steps()).hasSize(2);
        assertThat(spec.caching().enabled()).isTrue();
        assertThat(spec.caching().strategy()).isEqualTo("exact_prefix");
        assertThat(spec.compaction().enabled()).isTrue();
        assertThat(spec.compaction().immutableAnchors()).contains("Do not provide internal database credentials.");
        
        // Tool checks
        assertThat(spec.tools().local()).hasSize(2);
        assertThat(spec.tools().local().get(0).entrypoint()).isEqualTo("tools/refund.py:calculate_refund");
        assertThat(spec.tools().local().get(1).inlineCode()).isNotBlank();
        
        // MCP checks
        assertThat(spec.tools().mcp()).hasSize(2);
        assertThat(spec.tools().mcp().get(0).scope()).isEqualTo("group");
        assertThat(spec.tools().mcp().get(1).scope()).isEqualTo("global");

        // Verification tests
        assertThat(spec.verification().preDeployTests()).hasSize(1);
        assertThat(spec.verification().preDeployTests().get(0).testId()).isEqualTo("test_refund");
    }

    @Test
    void shouldRejectUnknownPropertiesToPreventTypos() {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: typo-agent
              version: "1.0.0"
              unknownTypoField: "oops"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
            """;

        assertThatThrownBy(() -> SpecParser.parseYaml(yaml))
            .isInstanceOf(SpecValidationException.class)
            .hasMessageContaining("unknownTypoField");
    }

    @Test
    void shouldRejectUndeclaredToolInStep() {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: missing-tool-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
                tools: ["ghost_tool"]
            """;

        assertThatThrownBy(() -> SpecParser.parseYaml(yaml))
            .isInstanceOf(SpecValidationException.class)
            .hasMessageContaining("ghost_tool");
    }

    @Test
    void shouldScrubMultipleReasoningBlocksInCIR() {
        String rawContent = """
            <thought>
            Step 1: Check user balance.
            </thought>
            Intermediate text.
            <thinking>
            Step 2: Confirm recipient details.
            </thinking>
            Transfer initiated successfully.
            """;

        CanonicalMessage msg = CanonicalMessage.assistantWithReasoning(rawContent, "Initial reasoning.");
        CanonicalMessage scrubbed = CIRNormalizer.sanitizeForNonReasoningModel(msg);

        assertThat(scrubbed.content()).doesNotContain("<thought>");
        assertThat(scrubbed.content()).doesNotContain("<thinking>");
        assertThat(scrubbed.content()).contains("Intermediate text.");
        assertThat(scrubbed.content()).contains("Transfer initiated successfully.");
        assertThat(scrubbed.rawReasoning()).contains("Initial reasoning.");
        assertThat(scrubbed.rawReasoning()).contains("Step 1: Check user balance.");
        assertThat(scrubbed.rawReasoning()).contains("Step 2: Confirm recipient details.");
    }

    @Test
    void shouldRejectZipSlipAttack(@TempDir Path tempDir) throws Exception {
        File maliciousZip = tempDir.resolve("malicious.zip").toFile();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(maliciousZip))) {
            ZipEntry entry = new ZipEntry("../../evil.sh");
            zos.putNextEntry(entry);
            zos.write("echo 'owned'".getBytes());
            zos.closeEntry();
        }

        File unpackDir = tempDir.resolve("target").toFile();
        assertThatThrownBy(() -> BundleManager.unpack(maliciousZip, unpackDir))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("directory traversal bounds");
    }

    @Test
    void shouldPackAndUnpackAgentBundle(@TempDir Path tempDir) throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: portable-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        File zipFile = tempDir.resolve("portable.zip").toFile();
        
        BundleManager.pack(spec, zipFile, Map.of(
            "tools/tax.py", "def calculate_vat(x): return x * 0.19\n"
        ));

        assertThat(zipFile).exists();

        File unpackDir = tempDir.resolve("unpacked").toFile();
        BundleManager.UnpackedBundle unpacked = BundleManager.unpack(zipFile, unpackDir);

        assertThat(unpacked.spec().metadata().name()).isEqualTo("portable-agent");
        assertThat(unpacked.files()).containsKey("tools/tax.py");
        assertThat(new File(unpackDir, "tools/tax.py")).exists();
    }

    @Test
    void shouldParseCustomerSupportExampleYaml() throws Exception {
        Path examplePath = Path.of("../examples/customer-support/agent.yaml");
        if (java.nio.file.Files.exists(examplePath)) {
            String content = java.nio.file.Files.readString(examplePath);
            AgentSpec spec = SpecParser.parseYaml(content);
            assertThat(spec.metadata().name()).isEqualTo("customer-support-agent");
            assertThat(spec.instructions()).contains("enterprise customer support assistant for ACME Corp");
            assertThat(spec.inputSchema()).isNotNull();
            assertThat(spec.inputSchema()).containsKey("properties");
            assertThat(spec.steps()).hasSize(2);
            assertThat(spec.steps().get(0).systemPrompt()).contains("Classify the user inquiry");
            assertThat(spec.steps().get(0).outputSchema()).isNotNull();
            assertThat(spec.steps().get(0).next()).isEqualTo("complex_resolution");
            assertThat(spec.tools().local()).hasSize(3);
            assertThat(spec.tools().mcp()).hasSize(1);
            assertThat(spec.verification().preDeployTests()).hasSize(2);
        }
    }

    @Test
    void shouldParseToolCatalogReferences() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: catalog-agent
              version: "1.0.0"
              environment: dev
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
                tools: ["calculate_vat", "lookup_order"]
            tools:
              catalog:
                - "calculate_vat"
                - "catalog/tools/lookup_order.yaml"
                - "arn:agentplatform:default-tenant:tool:def/process_refund:1.0.0"
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        assertThat(spec.tools().catalog()).hasSize(3);
        assertThat(spec.tools().catalog()).contains("calculate_vat", "catalog/tools/lookup_order.yaml");
    }

    @Test
    void shouldParseMemoryConfigurationYaml() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: memory-enabled-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            memory:
              enabled: true
              sharedKey: team-blackboard
              ownerGroup: sre-leads
              allowedGroups: ["sre-leads", "incident-responders"]
              writeAccess: allowed_groups
              claims:
                - key: infra-alerts
                  accessMode: READ_ONLY
                - key: team-blackboard
                  accessMode: READ_WRITE
              storage:
                durable: true
                ttlSeconds: 86400
                saveHistory: true
                maxSnapshots: 100
              publicFields: ["status", "summary"]
            steps:
              - id: step-1
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        assertThat(spec.memory()).isNotNull();
        assertThat(spec.memory().enabled()).isTrue();
        assertThat(spec.memory().sharedKey()).isEqualTo("team-blackboard");
        assertThat(spec.memory().ownerGroup()).isEqualTo("sre-leads");
        assertThat(spec.memory().allowedGroups()).containsExactly("sre-leads", "incident-responders");
        assertThat(spec.memory().writeAccess()).isEqualTo("allowed_groups");
        assertThat(spec.memory().claims()).hasSize(2);
        assertThat(spec.memory().claims().get(0).key()).isEqualTo("infra-alerts");
        assertThat(spec.memory().claims().get(0).isReadOnly()).isTrue();
        assertThat(spec.memory().storage().durable()).isTrue();
        assertThat(spec.memory().storage().ttlSeconds()).isEqualTo(86400L);
        assertThat(spec.memory().publicFields()).containsExactly("status", "summary");
    }

    @Test
    void shouldDefaultExecutionModeToToolCalling() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: default-mode-agent
              version: "1.0.0"
              environment: dev
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        assertThat(spec.executionMode()).isEqualTo("tool_calling");
        assertThat(spec.isToolCalling()).isTrue();
        assertThat(spec.isCodeMode()).isFalse();
    }

    @Test
    void shouldParseExplicitCodeModeAndLegacyReact() throws Exception {
        String codeModeYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: code-mode-agent
              version: "1.0.0"
              environment: dev
            executionMode: code_mode
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            """;

        AgentSpec codeSpec = SpecParser.parseYaml(codeModeYaml);
        assertThat(codeSpec.executionMode()).isEqualTo("code_mode");
        assertThat(codeSpec.isCodeMode()).isTrue();
        assertThat(codeSpec.isToolCalling()).isFalse();

        String reactYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: legacy-react-agent
              version: "1.0.0"
              environment: dev
            executionMode: react
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            """;

        AgentSpec reactSpec = SpecParser.parseYaml(reactYaml);
        assertThat(reactSpec.executionMode()).isEqualTo("react");
        assertThat(reactSpec.isToolCalling()).isTrue();
        assertThat(reactSpec.isCodeMode()).isFalse();
    }

    @Test
    void shouldParseSubagentAndChildWorkflowConfigurationYaml() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: lead-investigator
              version: "1.0.0"
              environment: prod
            maxStepTransitions: 50
            subagents:
              maxDepth: 4
              allowed:
                - fraud-analyzer
                - credit-auditor
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: audit_step
                subagent: fraud-analyzer
                subagentInput: "Audit user TX_123"
                sharedMemoryMount: "case-file/TX_123"
                onError: fallback_step
                historyMode: append
                next: finalize
              - id: fallback_step
                modelClass: default
              - id: finalize
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        assertThat(spec.maxStepTransitions()).isEqualTo(50);
        assertThat(spec.subagents()).isNotNull();
        assertThat(spec.subagents().maxDepth()).isEqualTo(4);
        assertThat(spec.subagents().allowed()).containsExactly("fraud-analyzer", "credit-auditor");

        assertThat(spec.steps()).hasSize(3);
        var step1 = spec.steps().get(0);
        assertThat(step1.id()).isEqualTo("audit_step");
        assertThat(step1.subagent()).isEqualTo("fraud-analyzer");
        assertThat(step1.subagentInput()).isEqualTo("Audit user TX_123");
        assertThat(step1.sharedMemoryMount()).isEqualTo("case-file/TX_123");
        assertThat(step1.onError()).isEqualTo("fallback_step");
        assertThat(step1.historyMode()).isEqualTo("append");
    }
}

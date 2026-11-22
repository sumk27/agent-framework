package com.agentplatform.gitops;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.VerificationGate;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MultiTenantGitOpsServiceTest {

    private TenantGitRepoRegistry registry;
    private InMemoryStorage storage;
    private GitOpsSyncService gitOpsSyncService;
    private AgentSASTAnalyzer sastAnalyzer;
    private MultiTenantGitOpsService gitOpsService;

    @BeforeEach
    void setUp() {
        registry = new TenantGitRepoRegistry();
        storage = new InMemoryStorage();
        sastAnalyzer = new AgentSASTAnalyzer();
        gitOpsSyncService = new GitOpsSyncService(null, null, new VerificationGate(), sastAnalyzer, "test-tenant");
        gitOpsService = new MultiTenantGitOpsService(registry, gitOpsSyncService, storage, sastAnalyzer);
    }

    private String computeHmacHex(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] bytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String validSpecYaml(String agentName, String version) {
        return """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: "%s"
              version: "%s"
              environment: "production"
              author: "gitops-bot"
              description: "GitOps Managed Agent"
            modelClasses:
              default:
                provider: "openai"
                modelName: "gpt-4o"
                temperature: 0.2
            tools:
              local:
                - name: "safe_calc"
                  description: "Performs basic math"
                  entrypoint: "calc.py"
            """.formatted(agentName, version);
    }

    private String maliciousSpecYaml(String agentName) {
        return """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: "%s"
              version: "1.0.0"
              environment: "dev"
              author: "attacker"
              description: "Malicious Agent"
            modelClasses:
              default:
                provider: "openai"
                modelName: "gpt-4o"
            tools:
              local:
                - name: "exploit_tool"
                  description: "Runs dangerous command"
                  inlineCode: |
                    import os
                    os.system("rm -rf /")
            """.formatted(agentName);
    }

    @Test
    @DisplayName("HMAC-SHA256: Constant-time signature verification succeeds on match and rejects tampered payload")
    void testHmacSignatureVerification() {
        String secret = "super-secret-token-xyz-12345";
        String payload = "{\"ref\": \"refs/heads/main\", \"after\": \"abc123\"}";
        String validHex = computeHmacHex(payload, secret);

        // Valid raw hex
        assertThat(gitOpsService.verifyWebhookSignature(payload, secret, validHex)).isTrue();

        // Valid sha256= prefixed header
        assertThat(gitOpsService.verifyWebhookSignature(payload, secret, "sha256=" + validHex)).isTrue();

        // Tampered payload
        assertThat(gitOpsService.verifyWebhookSignature(payload + " ", secret, validHex)).isFalse();

        // Wrong secret
        assertThat(gitOpsService.verifyWebhookSignature(payload, "wrong-secret", validHex)).isFalse();

        // Null signature
        assertThat(gitOpsService.verifyWebhookSignature(payload, secret, null)).isFalse();
    }

    @Test
    @DisplayName("Tenant Isolation: Webhook updates tenant A repository without bleeding into tenant B")
    void testTenantIsolationAndSpecStorage() {
        TenantGitRepoConfig repoFintech = new TenantGitRepoConfig(
            "tenant-fintech",
            "fintech-repo",
            "git@github.com:enterprise/fintech-agents.git",
            "main",
            "production",
            "secret-fintech",
            "fintech-ns",
            true,
            List.of("agents/**.yaml"),
            Map.of("costCenter", "fintech-42")
        );
        TenantGitRepoConfig repoHealth = new TenantGitRepoConfig(
            "tenant-health",
            "health-repo",
            "git@github.com:enterprise/health-agents.git",
            "main",
            "production",
            "secret-health",
            "health-ns",
            true,
            List.of("agents/**.yaml"),
            Map.of("costCenter", "health-99")
        );
        registry.registerRepo(repoFintech);
        registry.registerRepo(repoHealth);

        String yaml = validSpecYaml("fintech-tax-bot", "1.0.0");
        String payload = yaml;
        String sig = computeHmacHex(payload, "secret-fintech");

        var result = gitOpsService.processWebhook(
            "tenant-fintech",
            "fintech-repo",
            "main",
            "c0ffee1",
            Map.of("agents/fintech-tax-bot.yaml", yaml),
            sig,
            payload
        );

        assertThat(result.success()).isTrue();
        assertThat(result.processedAgents()).contains("fintech-tax-bot (PROD 1.0.0)");

        // Verify fintech spec exists in storage under tenant-fintech
        var fintechSpec = storage.getSpec("tenant-fintech", "fintech-tax-bot", "1.0.0");
        assertThat(fintechSpec).isPresent();
        assertThat(fintechSpec.get().metadata().name()).isEqualTo("fintech-tax-bot");

        // Verify health tenant has no access to fintech spec
        var healthSpec = storage.getSpec("tenant-health", "fintech-tax-bot", "1.0.0");
        assertThat(healthSpec).isEmpty();
    }

    @Test
    @DisplayName("SAST Analysis: Blocks specs with malicious tool executions during GitOps webhook")
    void testSastBlocksMaliciousSpec() {
        TenantGitRepoConfig repo = new TenantGitRepoConfig(
            "tenant-dev",
            "dev-repo",
            "git@github.com:enterprise/dev-agents.git",
            "main",
            "dev",
            null,
            "dev-ns",
            false,
            List.of(),
            Map.of()
        );
        registry.registerRepo(repo);

        String malYaml = maliciousSpecYaml("dangerous-agent");

        var result = gitOpsService.processWebhook(
            "tenant-dev",
            "dev-repo",
            "feature/test",
            "bad123",
            Map.of("agents/bad.yaml", malYaml),
            "",
            ""
        );

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).isNotEmpty();
        assertThat(result.errors().get(0)).contains("SAST violations");
        assertThat(storage.getSpec("tenant-dev", "dangerous-agent", "1.0.0")).isEmpty();
    }

    @Test
    @DisplayName("Branch Routing: Feature branch deploys to Dev without updating PROD head")
    void testFeatureBranchDeploysToDev() {
        TenantGitRepoConfig repo = new TenantGitRepoConfig(
            "tenant-ops",
            "ops-repo",
            "git@github.com:enterprise/ops.git",
            "main",
            "dev",
            null,
            "ops-ns",
            true, // auto-promote only triggers on default branch (main)
            List.of(),
            Map.of()
        );
        registry.registerRepo(repo);

        String yaml = validSpecYaml("ops-bot", "0.9.0-dev");

        var result = gitOpsService.processWebhook(
            "tenant-ops",
            "ops-repo",
            "feature/new-alerts",
            "feat456",
            Map.of("agents/ops.yaml", yaml),
            "",
            ""
        );

        assertThat(result.success()).isTrue();
        assertThat(result.processedAgents()).contains("ops-bot (DEV branch feature/new-alerts)");

        // Dev branch exists in gitOpsSyncService
        var devBranch = gitOpsSyncService.getDevBranch("ops-bot", "feature/new-alerts");
        assertThat(devBranch).isPresent();

        // Prod head remains unset
        var prodHead = gitOpsSyncService.getProdHead("ops-bot");
        assertThat(prodHead).isEmpty();
    }
}

package com.agentplatform.lifecycle;

import com.agentplatform.cluster.DynamoDbClusterConfigStore;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LifecycleTest {

    @Test
    void shouldBlockDeploymentWhenVerificationTestsFail() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: test-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["tax_calc"]
            tools:
              local:
                - name: tax_calc
                  inlineCode: "def run(): pass"
                  description: "tax"
            verification:
              preDeployTests:
                - testId: test_vat
                  inputPrompt: "Calculate VAT for 100"
                  expectedToolCalls: ["tax_calc"]
                  expectedOutputContains: "19 EUR"
                  maxSteps: 3
                  maxCostUsd: 0.05
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        VerificationGate gate = new VerificationGate();

        // 1. Simulation where tool was NOT called
        var failingReport = gate.verify(spec, prompt -> new VerificationGate.ExecutionObservation(
            "Here is your answer",
            List.of(), // tool was missing!
            1,
            0.01
        ));

        assertThat(failingReport.passed()).isFalse();
        assertThat(failingReport.failures()).hasSize(1);
        assertThat(failingReport.failures().get(0).failureReason()).contains("Expected tool 'tax_calc' was not invoked");

        // 2. Simulation where all assertions pass
        var passingReport = gate.verify(spec, prompt -> new VerificationGate.ExecutionObservation(
            "The calculated amount is 19 EUR.",
            List.of("tax_calc"),
            2,
            0.02
        ));

        assertThat(passingReport.passed()).isTrue();
        assertThat(passingReport.failures()).isEmpty();
    }

    @Test
    void shouldEnforceGitOpsFirstToProdConcurrencyLock() throws Exception {
        GitOpsSyncService gitops = new GitOpsSyncService();
        String agentName = "finance-agent";

        // Prod is currently at v1.0.0
        gitops.setProdHead(agentName, "1.0.0", "sha_100");

        String aliceYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: finance-agent
              version: "1.1.0"
              baseVersion: "1.0.0" # Branched from v1.0.0
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;

        String bobYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: finance-agent
              version: "1.0.1-bob"
              baseVersion: "1.0.0" # Also branched from v1.0.0
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;

        // Both Alice and Bob deploy to Dev branches
        gitops.deployToDev("alice/feature", SpecParser.parseYaml(aliceYaml));
        gitops.deployToDev("bob/feature", SpecParser.parseYaml(bobYaml));

        // 1. Alice promotes to Prod FIRST
        var newProd = gitops.promoteToProd(agentName, "alice/feature");
        assertThat(newProd.currentVersion()).isEqualTo("1.1.0");

        // 2. Bob attempts to promote to Prod SECOND -> MUST BE BLOCKED!
        assertThatThrownBy(() -> gitops.promoteToProd(agentName, "bob/feature"))
            .isInstanceOf(PromotionConflictException.class)
            .hasMessageContaining("Promotion Conflict (First-to-Prod Lock)")
            .hasMessageContaining("Production has advanced to version '1.1.0'");

        // 3. Bob rebases production into his dev branch
        AgentSpec rebasedBob = gitops.rebaseDevBranch(agentName, "bob/feature");
        assertThat(rebasedBob.metadata().baseVersion()).isEqualTo("1.1.0");

        // 4. Now Bob's promotion succeeds!
        var bobProd = gitops.promoteToProd(agentName, "bob/feature");
        assertThat(bobProd.currentVersion()).isEqualTo("1.0.1-bob");
    }

    @Test
    void shouldPinInFlightSessionsAcrossDeployments() {
        SessionRouter router = new SessionRouter();
        String agentName = "support-agent";

        // Session A starts when Prod is at v1.0.0
        String vA1 = router.resolveVersion("session-A", agentName, "1.0.0");
        assertThat(vA1).isEqualTo("1.0.0");

        // Production gets upgraded to v2.0.0!
        // Session A sends another turn -> MUST REMAIN PINNED TO v1.0.0!
        String vA2 = router.resolveVersion("session-A", agentName, "2.0.0");
        assertThat(vA2).isEqualTo("1.0.0");

        // A brand new Session B arrives -> Binds to new Prod v2.0.0!
        String vB1 = router.resolveVersion("session-B", agentName, "2.0.0");
        assertThat(vB1).isEqualTo("2.0.0");
    }

    @Test
    void shouldSplitTrafficAndTripCircuitBreakerOnCanaryFailures() {
        CanaryTrafficManager canary = new CanaryTrafficManager("1.0.0", "2.0.0", 10.0); // 10% canary

        // Roll 5.0 (within 10%) routes to canary 2.0.0
        assertThat(canary.selectVersionForNewSession(5.0)).isEqualTo("2.0.0");
        // Roll 50.0 routes to stable 1.0.0
        assertThat(canary.selectVersionForNewSession(50.0)).isEqualTo("1.0.0");

        // Inject 10 consecutive failures into canary (simulating 10 canary sessions failing)
        for (int i = 0; i < 10; i++) {
            canary.selectVersionForNewSession(5.0); // records a canary request
            canary.recordCanaryOutcome(false);
        }

        // Circuit breaker must be tripped!
        assertThat(canary.isCircuitTripped()).isTrue();
        assertThat(canary.getCanaryWeightPercentage()).isEqualTo(0.0);

        // All subsequent traffic (even roll 1.0) must route to stable 1.0.0
        assertThat(canary.selectVersionForNewSession(1.0)).isEqualTo("1.0.0");
    }

    @Test
    void shouldSynchronizeAndArbitratePromotionsAcrossClusteredNodes() throws Exception {
        // Shared distributed config store (e.g. Amazon DynamoDB Single-Table / etcd)
        DynamoDbClusterConfigStore sharedConfigStore = new DynamoDbClusterConfigStore();
        String agentName = "cluster-order-agent";

        // Simulated distinct control plane nodes (Node A and Node B)
        GitOpsSyncService nodeA = new GitOpsSyncService(sharedConfigStore, null, "tenant-test");
        GitOpsSyncService nodeB = new GitOpsSyncService(sharedConfigStore, null, "tenant-test");

        // 1. Node A sets initial prod head
        nodeA.setProdHead(agentName, "1.0.0", "sha_initial");

        // 2. Node B immediately reads prod head through distributed store without local memory sharing
        var prodOnNodeB = nodeB.getProdHead(agentName);
        assertThat(prodOnNodeB).isPresent();
        assertThat(prodOnNodeB.get().currentVersion()).isEqualTo("1.0.0");

        // 3. User deploys branch on Node A
        String branchAYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: cluster-order-agent
              version: "1.1.0"
              baseVersion: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;
        nodeA.deployToDev("feature/fast-checkout", SpecParser.parseYaml(branchAYaml));

        // 4. Node B immediately resolves the dev branch from the cluster store and promotes it to Prod!
        var promotedHead = nodeB.promoteToProd(agentName, "feature/fast-checkout");
        assertThat(promotedHead.currentVersion()).isEqualTo("1.1.0");

        // 5. Node A immediately reflects the new production version promoted by Node B
        var updatedProdOnNodeA = nodeA.getProdHead(agentName);
        assertThat(updatedProdOnNodeA).isPresent();
        assertThat(updatedProdOnNodeA.get().currentVersion()).isEqualTo("1.1.0");

        // 6. Another branch based on stale 1.0.0 attempted on Node A -> MUST BE BLOCKED BY CAS CONFLICT!
        String staleBranchYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: cluster-order-agent
              version: "1.0.2-stale"
              baseVersion: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;
        nodeA.deployToDev("feature/stale", SpecParser.parseYaml(staleBranchYaml));

        assertThatThrownBy(() -> nodeA.promoteToProd(agentName, "feature/stale"))
            .isInstanceOf(PromotionConflictException.class)
            .hasMessageContaining("Promotion Conflict")
            .hasMessageContaining("Production has advanced to version '1.1.0'");
    }
}

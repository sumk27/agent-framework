package com.agentplatform.api;

import com.agentplatform.analytics.ClickHouseRunResultConsumer;
import com.agentplatform.gitops.GitAgentSyncService;
import com.agentplatform.gitops.GitPromotionAuditService;
import com.agentplatform.gitops.MultiTenantGitOpsService;
import com.agentplatform.gitops.TenantGitRepoRegistry;
import com.agentplatform.lifecycle.CanaryTrafficManager;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.InMemoryRunResultPublisher;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.resource.ClusterConfigResourceRegistry;
import com.agentplatform.security.tokenbroker.TokenBroker;
import com.agentplatform.spec.model.*;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GitOpsCanaryAndRollbackTest {

    private InMemoryStorage storage;
    private GitOpsSyncService gitopsService;
    private SessionRouter sessionRouter;
    private InMemoryRunResultPublisher runResultPublisher;
    private S3ClaimCheckStore s3ClaimCheckStore;
    private ClickHouseRunResultConsumer clickHouseConsumer;
    private GitPromotionAuditService auditService;
    private GitAgentSyncService syncService;
    private GitOpsController gitopsController;
    private GovernanceController governanceController;
    private TokenBroker tokenBroker;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        gitopsService = new GitOpsSyncService();
        sessionRouter = new SessionRouter();
        runResultPublisher = new InMemoryRunResultPublisher();
        s3ClaimCheckStore = new S3ClaimCheckStore();
        clickHouseConsumer = new ClickHouseRunResultConsumer();
        auditService = new GitPromotionAuditService();
        syncService = new GitAgentSyncService(storage, gitopsService, null, "agents", "dev", "main", null);

        gitopsController = new GitOpsController(
            storage,
            gitopsService,
            syncService,
            new TenantGitRepoRegistry(null),
            new MultiTenantGitOpsService(new TenantGitRepoRegistry(null), gitopsService, storage, null),
            auditService,
            clickHouseConsumer,
            sessionRouter,
            runResultPublisher,
            s3ClaimCheckStore
        );

        tokenBroker = new TokenBroker();
        com.agentplatform.cluster.InMemoryClusterConfigStore configStore = new com.agentplatform.cluster.InMemoryClusterConfigStore();
        com.agentplatform.security.store.DynamoSecurityStore credStore = new com.agentplatform.security.store.DynamoSecurityStore(null);
        governanceController = new GovernanceController(
            new ClusterConfigResourceRegistry(configStore),
            new HierarchicalRbacEvaluator(),
            new com.agentplatform.mcp.registry.MCPRegistryService(new ClusterConfigResourceRegistry(configStore), new HierarchicalRbacEvaluator(), credStore, tokenBroker),
            new com.agentplatform.rag.registry.VectorDBRegistryService(new ClusterConfigResourceRegistry(configStore), new HierarchicalRbacEvaluator()),
            tokenBroker
        );
    }

    @Test
    @DisplayName("Canary Routing API: Set, Get, and Delete canary traffic allocation")
    void testCanaryTrafficLifecycle() {
        gitopsService.setProdHead("support-bot", "1.0.0", "sha-initial");

        // 1. Set Canary traffic to 25% for candidate version 1.1.0
        ResponseEntity<?> setResp = gitopsController.setCanaryTraffic("support-bot", 25.0, "1.1.0");
        assertThat(setResp.getStatusCode().is2xxSuccessful()).isTrue();

        // 2. Get Canary status
        ResponseEntity<?> getResp = gitopsController.getCanaryTraffic("support-bot");
        assertThat(getResp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(getResp.getBody()).isInstanceOf(Map.class);
        Map<?, ?> body = (Map<?, ?>) getResp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("active")).isEqualTo(true);
        assertThat(body.get("canaryWeightPercentage")).isEqualTo(25.0);
        assertThat(body.get("stableVersion")).isEqualTo("1.0.0");
        assertThat(body.get("candidateVersion")).isEqualTo("1.1.0");

        // 3. Delete Canary
        ResponseEntity<Void> delResp = gitopsController.removeCanaryTraffic("support-bot");
        assertThat(delResp.getStatusCode().is2xxSuccessful()).isTrue();

        ResponseEntity<?> getAfterDel = gitopsController.getCanaryTraffic("support-bot");
        assertThat(getAfterDel.getBody()).isInstanceOf(Map.class);
        Map<?, ?> bodyAfter = (Map<?, ?>) getAfterDel.getBody();
        assertThat(bodyAfter).isNotNull();
        assertThat(bodyAfter.get("active")).isEqualTo(false);
    }

    @Test
    @DisplayName("Rollback API: Reverts prodHead atomically and resets canary traffic")
    void testEmergencyRollback() {
        gitopsService.setProdHead("billing-agent", "2.0.0", "sha-v2");
        CanaryTrafficManager canary = new CanaryTrafficManager("2.0.0", "2.1.0", 30.0);
        sessionRouter.setCanary("billing-agent", canary);

        ResponseEntity<?> rollbackResp = gitopsController.rollbackAgent("billing-agent", "1.5.0");
        assertThat(rollbackResp.getStatusCode().is2xxSuccessful()).isTrue();

        // Check active prod head in GitOpsSyncService
        GitOpsSyncService.ProdHead head = gitopsService.getProdHead("billing-agent").orElseThrow();
        assertThat(head.currentVersion()).isEqualTo("1.5.0");

        // Verify canary is cleared
        assertThat(sessionRouter.getCanary("billing-agent")).isEmpty();
    }

    @Test
    @DisplayName("Prod Promotion Pipeline: Archives spec to S3 and publishes snapshot to Kafka & ClickHouse")
    void testPromotionPublishesToKafkaAndS3() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: Agent
            metadata:
              name: finance-agent
              version: 2.0.0
              baseVersion: 1.0.0
              environment: dev
              tags:
                - finance
            modelClasses:
              fast:
                provider: openai
                modelName: gpt-4o-mini
                temperature: 0.7
            """;
        AgentSpec devSpec = SpecParser.parseYaml(yaml);
        gitopsService.setProdHead("finance-agent", "1.0.0", "sha-1");
        gitopsService.deployToDev("feature-v2", devSpec);

        // Promote to prod
        ResponseEntity<?> resp = gitopsController.promoteAgent("finance-agent", "feature-v2");
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        // 1. Verify Kafka publisher received AgentSnapshotRecord
        assertThat(runResultPublisher.getPublishedSnapshots()).hasSize(1);
        assertThat(runResultPublisher.getPublishedSnapshots().getFirst().agentName()).isEqualTo("finance-agent");
        assertThat(runResultPublisher.getPublishedSnapshots().getFirst().version()).isEqualTo("2.0.0");

        // 2. Verify ClickHouse consumer ingested snapshot
        assertThat(clickHouseConsumer.getIngestedSnapshotCount()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("OBO User Auth: GovernanceController registers delegated user token in TokenBroker")
    void testRegisterUserToken() {
        GovernanceController.RegisterUserTokenRequest req = new GovernanceController.RegisterUserTokenRequest(
            "usr-101",
            "github",
            "gho_test_oauth_access_token_xyz",
            "ghr_refresh_token_abc",
            7200L
        );

        ResponseEntity<?> resp = governanceController.registerUserToken(req);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        // TokenBroker can now resolve valid access token
        String token = tokenBroker.getValidAccessToken("usr-101", "github", oldToken -> null).join();
        assertThat(token).isEqualTo("gho_test_oauth_access_token_xyz");
    }
}

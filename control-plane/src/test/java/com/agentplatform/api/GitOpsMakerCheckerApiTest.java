package com.agentplatform.api;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.gitops.GitAgentSyncService;
import com.agentplatform.gitops.GitPromotionAuditService;
import com.agentplatform.gitops.MultiTenantGitOpsService;
import com.agentplatform.gitops.PromotionApprovalService;
import com.agentplatform.gitops.TenantGitRepoRegistry;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GitOpsMakerCheckerApiTest {

    private InMemoryStorage storage;
    private InMemoryClusterConfigStore configStore;
    private GitOpsSyncService gitopsService;
    private PromotionApprovalService approvalService;
    private GitOpsController controller;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        configStore = new InMemoryClusterConfigStore();
        gitopsService = new GitOpsSyncService(configStore, null, null, null, null, "default-tenant");
        approvalService = new PromotionApprovalService(configStore);

        controller = new GitOpsController(
                storage,
                gitopsService,
                new GitAgentSyncService(storage, gitopsService, null, "agents", "dev", "main", null),
                new TenantGitRepoRegistry(null),
                new MultiTenantGitOpsService(new TenantGitRepoRegistry(null), gitopsService, storage, null),
                new GitPromotionAuditService(),
                null,
                null,
                null,
                null,
                approvalService
        );
    }

    private AgentSpec createSpec(String name, String version, @org.jspecify.annotations.Nullable String baseVersion, String ownerGroup, boolean requireApproval) {
        return new AgentSpec(
                "agentplatform.io/v1alpha1",
                "AgentSpec",
                new MetadataDef(name, version, baseVersion, "dev", "author", "desc", List.of()),
                null,
                null,
                new RBACConfig(ownerGroup, List.of(ownerGroup), List.of(), requireApproval),
                Map.of(),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "tool_calling",
                null
        );
    }

    @Test
    @DisplayName("Direct Promotion: When requireApprovalToDeploy is false, promote succeeds immediately")
    void testDirectPromotionWhenApprovalNotRequired() {
        AgentSpec spec = createSpec("open-bot", "1.0.0", null, "engineering", false);
        gitopsService.deployToDev("dev", spec);

        ResponseEntity<?> resp = controller.promoteAgent("open-bot", "dev", "dev-user", "engineering", "default-tenant");
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<?, ?> body = (Map<?, ?>) resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("status")).isEqualTo("PROMOTED");
        assertThat(body.get("version")).isEqualTo("1.0.0");
    }

    @Test
    @DisplayName("Maker-Checker: When requireApprovalToDeploy is true, promote creates PENDING_APPROVAL request")
    void testMakerCheckerFlowEndToEnd() {
        // 1. Establish prod baseline at 1.0.0
        AgentSpec prodSpec = createSpec("sre-lead", "1.0.0", null, "sre-team", true);
        gitopsService.deployToDev("main", prodSpec);
        gitopsService.setProdHead("sre-lead", "1.0.0", "sha_init");

        // 2. Developer (Maker 'sumeet') creates candidate branch dev/sumeet-opt with baseVersion 1.0.0
        AgentSpec candidateSpec = createSpec("sre-lead", "1.1.0", "1.0.0", "sre-team", true);
        gitopsService.deployToDev("dev/sumeet-opt", candidateSpec);

        // 3. Maker calls promote endpoint
        ResponseEntity<?> promoteResp = controller.promoteAgent(
                "sre-lead", "dev/sumeet-opt", "sumeet", "sre-team", "default-tenant");

        assertThat(promoteResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Map<?, ?> promoteBody = (Map<?, ?>) promoteResp.getBody();
        assertThat(promoteBody).isNotNull();
        assertThat(promoteBody.get("status")).isEqualTo("PENDING_APPROVAL");
        String requestId = (String) promoteBody.get("requestId");
        assertThat(requestId).isNotNull();

        // Prod head is NOT yet updated!
        assertThat(gitopsService.getProdHead("sre-lead").orElseThrow().currentVersion()).isEqualTo("1.0.0");

        // 4. Maker tries to self-approve -> Forbidden (Separation of Duties)
        ResponseEntity<?> selfApproveResp = controller.approvePromotion(
                "sre-lead", requestId, "sumeet", "sre-team", "default-tenant", null);
        assertThat(selfApproveResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 5. Unauthorized user from another group tries to approve -> Forbidden
        ResponseEntity<?> unauthResp = controller.approvePromotion(
                "sre-lead", requestId, "charlie", "finance-team", "default-tenant", null);
        assertThat(unauthResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 6. Code Owner (SRE peer 'alice' in sre-team) approves -> Succeeds and advances prodHead
        ResponseEntity<?> approveResp = controller.approvePromotion(
                "sre-lead", requestId, "alice", "sre-team", "default-tenant",
                Map.of("comment", "Latency tests passed and diff verified"));

        assertThat(approveResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<?, ?> approveBody = (Map<?, ?>) approveResp.getBody();
        assertThat(approveBody).isNotNull();
        assertThat(approveBody.get("status")).isEqualTo("PROMOTED");
        assertThat(approveBody.get("checkerId")).isEqualTo("alice");
        assertThat(approveBody.get("checkerRole")).isEqualTo("code-owner");

        // Prod head is now updated to 1.1.0!
        assertThat(gitopsService.getProdHead("sre-lead").orElseThrow().currentVersion()).isEqualTo("1.1.0");
    }

    @Test
    @DisplayName("Retool Multi-Dev: Multiple developers working concurrently on isolated feature branches")
    void testRetoolMultiDevBranches() {
        AgentSpec devAlice = createSpec("multi-agent", "1.1.0-alpha", "1.0.0", "sre-team", true);
        AgentSpec devBob = createSpec("multi-agent", "1.1.0-beta", "1.0.0", "sre-team", true);

        gitopsService.deployToDev("dev/alice-feature", devAlice);
        gitopsService.deployToDev("dev/bob-feature", devBob);

        ResponseEntity<Set<String>> branchResp = controller.listBranches("multi-agent");
        assertThat(branchResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(branchResp.getBody()).contains("dev/alice-feature", "dev/bob-feature");
    }
}

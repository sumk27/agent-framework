package com.agentplatform.gitops;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromotionApprovalServiceTest {

    private InMemoryClusterConfigStore configStore;
    private PromotionApprovalService service;

    @BeforeEach
    void setUp() {
        configStore = new InMemoryClusterConfigStore();
        service = new PromotionApprovalService(configStore);
    }

    private AgentSpec createSpec(String name, String version, String ownerGroup) {
        return new AgentSpec(
                "agentplatform.io/v1alpha1",
                "AgentSpec",
                new MetadataDef(name, version, "1.0.0", "dev", "author", "desc", List.of()),
                null,
                null,
                new RBACConfig(ownerGroup, List.of(ownerGroup), List.of(), true),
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
    @DisplayName("Maker creates promotion request with PENDING_APPROVAL status")
    void testCreatePromotionRequest() {
        PromotionRequest req = service.createRequest(
                "default-tenant",
                "sre-bot",
                "dev/sumeet-fix",
                "1.1.0",
                "sumeet",
                List.of("sre-team"),
                "+ modified prompt",
                Map.of("testsPassed", 3)
        );

        assertThat(req).isNotNull();
        assertThat(req.status()).isEqualTo(PromotionRequest.PromotionStatus.PENDING_APPROVAL);
        assertThat(req.makerId()).isEqualTo("sumeet");
        assertThat(req.candidateBranch()).isEqualTo("dev/sumeet-fix");
        assertThat(req.candidateVersion()).isEqualTo("1.1.0");

        Optional<PromotionRequest> retrieved = service.getRequest("default-tenant", "sre-bot", req.id());
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().makerId()).isEqualTo("sumeet");
    }

    @Test
    @DisplayName("Separation of Duties: Maker cannot approve their own promotion request")
    void testSeparationOfDutiesEnforced() {
        AgentSpec spec = createSpec("sre-bot", "1.1.0", "sre-team");
        PromotionRequest req = service.createRequest(
                "default-tenant", "sre-bot", "dev/sumeet-fix", "1.1.0",
                "sumeet", List.of("sre-team"), null, null
        );

        assertThatThrownBy(() -> service.approve(
                "default-tenant", "sre-bot", req.id(),
                "sumeet", List.of("sre-team"), "Looks good to me", spec
        ))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("Separation of duties violation: Maker 'sumeet' cannot approve their own promotion request");
    }

    @Test
    @DisplayName("Unauthorized Checker: Non-owner without platform-admin cannot approve")
    void testUnauthorizedCheckerRejected() {
        AgentSpec spec = createSpec("sre-bot", "1.1.0", "sre-team");
        PromotionRequest req = service.createRequest(
                "default-tenant", "sre-bot", "dev/sumeet-fix", "1.1.0",
                "sumeet", List.of("sre-team"), null, null
        );

        assertThatThrownBy(() -> service.approve(
                "default-tenant", "sre-bot", req.id(),
                "bob", List.of("marketing-team"), "Approve from marketing", spec
        ))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("not authorized to approve. Must belong to Code Owner group 'sre-team' or 'platform-admin'");
    }

    @Test
    @DisplayName("Code Owner Approval: SRE peer in sre-team can approve")
    void testCodeOwnerApprovalSuccess() {
        AgentSpec spec = createSpec("sre-bot", "1.1.0", "sre-team");
        PromotionRequest req = service.createRequest(
                "default-tenant", "sre-bot", "dev/sumeet-fix", "1.1.0",
                "sumeet", List.of("sre-team"), null, null
        );

        PromotionRequest approved = service.approve(
                "default-tenant", "sre-bot", req.id(),
                "alice", List.of("sre-team"), "Verified prompt and latency metrics", spec
        );

        assertThat(approved.status()).isEqualTo(PromotionRequest.PromotionStatus.APPROVED);
        assertThat(approved.checkerId()).isEqualTo("alice");
        assertThat(approved.checkerRole()).isEqualTo("code-owner");
        assertThat(approved.checkerComment()).isEqualTo("Verified prompt and latency metrics");
        assertThat(approved.reviewedAt()).isNotNull();
    }

    @Test
    @DisplayName("Platform Admin Override: Admin can approve promotion across any team")
    void testPlatformAdminApprovalSuccess() {
        AgentSpec spec = createSpec("sre-bot", "1.1.0", "sre-team");
        PromotionRequest req = service.createRequest(
                "default-tenant", "sre-bot", "dev/sumeet-fix", "1.1.0",
                "sumeet", List.of("sre-team"), null, null
        );

        PromotionRequest approved = service.approve(
                "default-tenant", "sre-bot", req.id(),
                "super-admin", List.of("platform-admin"), "Emergency hotfix sign-off", spec
        );

        assertThat(approved.status()).isEqualTo(PromotionRequest.PromotionStatus.APPROVED);
        assertThat(approved.checkerId()).isEqualTo("super-admin");
        assertThat(approved.checkerRole()).isEqualTo("platform-admin");
        assertThat(approved.checkerComment()).isEqualTo("Emergency hotfix sign-off");
    }

    @Test
    @DisplayName("Checker Rejection: Code Owner or Admin can reject with reason")
    void testCheckerRejection() {
        AgentSpec spec = createSpec("sre-bot", "1.1.0", "sre-team");
        PromotionRequest req = service.createRequest(
                "default-tenant", "sre-bot", "dev/sumeet-fix", "1.1.0",
                "sumeet", List.of("sre-team"), null, null
        );

        PromotionRequest rejected = service.reject(
                "default-tenant", "sre-bot", req.id(),
                "alice", List.of("sre-team"), "Memory limits too low for prod traffic", spec
        );

        assertThat(rejected.status()).isEqualTo(PromotionRequest.PromotionStatus.REJECTED);
        assertThat(rejected.checkerId()).isEqualTo("alice");
        assertThat(rejected.checkerComment()).isEqualTo("Memory limits too low for prod traffic");
    }

    @Test
    @DisplayName("List and filter promotion requests")
    void testListRequests() {
        service.createRequest("default-tenant", "sre-bot", "dev/b1", "1.1.0", "u1", List.of("sre-team"), null, null);
        service.createRequest("default-tenant", "sre-bot", "dev/b2", "1.2.0", "u2", List.of("sre-team"), null, null);

        List<PromotionRequest> all = service.listRequests("default-tenant", "sre-bot", null);
        assertThat(all).hasSize(2);

        List<PromotionRequest> pending = service.listRequests("default-tenant", "sre-bot", PromotionRequest.PromotionStatus.PENDING_APPROVAL);
        assertThat(pending).hasSize(2);
    }
}

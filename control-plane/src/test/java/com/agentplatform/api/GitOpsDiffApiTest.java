package com.agentplatform.api;

import com.agentplatform.analytics.ClickHouseRunResultConsumer;
import com.agentplatform.gitops.GitAgentSyncService;
import com.agentplatform.gitops.GitPromotionAuditService;
import com.agentplatform.gitops.MultiTenantGitOpsService;
import com.agentplatform.gitops.TenantGitRepoRegistry;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.messaging.InMemoryRunResultPublisher;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GitOpsDiffApiTest {

    private InMemoryStorage storage;
    private GitOpsSyncService gitopsService;
    private GitOpsController gitopsController;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        gitopsService = new GitOpsSyncService();
        var syncService = new GitAgentSyncService(storage, gitopsService, null, "agents", "dev", "main", null);

        gitopsController = new GitOpsController(
            storage,
            gitopsService,
            syncService,
            new TenantGitRepoRegistry(null),
            new MultiTenantGitOpsService(new TenantGitRepoRegistry(null), gitopsService, storage, null),
            new GitPromotionAuditService(),
            new ClickHouseRunResultConsumer(),
            null,
            new InMemoryRunResultPublisher(),
            new S3ClaimCheckStore()
        );
    }

    private AgentSpec createSpec(String name, String version, String instructions, List<StepDef> steps) {
        MetadataDef metadata = new MetadataDef(
            name,
            version,
            null,
            "prod",
            "team-a",
            "Support agent",
            List.of("prod"),
            VersionMigrationPolicy.PIN_TO_OLD
        );
        return new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            metadata,
            instructions,
            null,
            null,
            Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)),
            steps,
            null,
            null,
            ToolCollectionDef.empty(),
            null,
            null,
            null,
            null
        );
    }

    @Test
    @DisplayName("Retool-style Pre-Promotion Diff: Detects added and modified steps between dev and prod")
    void testPrePromotionDiffWithChanges() {
        // Active Prod: 1.0.0 with step1
        StepDef step1 = new StepDef("step1", "FAST_CHEAP", "Prompt 1", List.of("lookup"), 30);
        AgentSpec prodSpec = createSpec("support-agent", "1.0.0", "Instructions v1", List.of(step1));
        storage.saveSpec("default-tenant", prodSpec);
        gitopsService.setProdHead("support-agent", "1.0.0", "sha-prod-111");

        // Feature/Dev Branch: 1.1.0 with step1 modified and step2 added
        StepDef step1Modified = new StepDef("step1", "REASONING_PREMIUM", "Prompt 1 Modified", List.of("lookup"), 45);
        StepDef step2New = new StepDef("step2", "FAST_CHEAP", "Prompt 2", List.of(), 30);
        AgentSpec devSpec = createSpec("support-agent", "1.1.0", "Instructions v2 with updates", List.of(step1Modified, step2New));
        gitopsService.deployToDev("feature-refunds", devSpec);

        ResponseEntity<?> res = gitopsController.getAgentDiff("support-agent", "feature-refunds", "main", "default-tenant");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isInstanceOf(GitOpsController.AgentSpecDiff.class);

        var diff = (GitOpsController.AgentSpecDiff) res.getBody();
        assertThat(diff.agentName()).isEqualTo("support-agent");
        assertThat(diff.sourceBranch()).isEqualTo("feature-refunds");
        assertThat(diff.targetBranch()).isEqualTo("main");
        assertThat(diff.sourceVersion()).isEqualTo("1.1.0");
        assertThat(diff.targetVersion()).isEqualTo("1.0.0");
        assertThat(diff.hasChanges()).isTrue();

        // Check Diff Summary
        assertThat(diff.summary().stepsAdded()).isEqualTo(1);
        assertThat(diff.summary().stepsRemoved()).isEqualTo(0);
        assertThat(diff.summary().stepsModified()).isEqualTo(1);
        assertThat(diff.summary().instructionsChanged()).isTrue();

        // Check Unified Diff Lines
        assertThat(diff.diffLines()).isNotEmpty();
        assertThat(diff.diffLines()).anyMatch(l -> l.startsWith("+ ") && l.contains("1.1.0"));
        assertThat(diff.diffLines()).anyMatch(l -> l.startsWith("- ") && l.contains("1.0.0"));
    }

    @Test
    @DisplayName("Retool-style Pre-Promotion Diff: Clean match with hasChanges=false when specs are identical")
    void testPrePromotionDiffIdentical() {
        StepDef step1 = new StepDef("step1", "FAST_CHEAP", "Prompt 1", List.of(), 30);
        AgentSpec spec = createSpec("identical-agent", "1.0.0", "Instructions", List.of(step1));
        storage.saveSpec("default-tenant", spec);
        gitopsService.setProdHead("identical-agent", "1.0.0", "sha-prod-222");
        gitopsService.deployToDev("dev", spec);

        ResponseEntity<?> res = gitopsController.getAgentDiff("identical-agent", "dev", "main", "default-tenant");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);

        var diff = (GitOpsController.AgentSpecDiff) res.getBody();
        assertThat(diff.hasChanges()).isFalse();
        assertThat(diff.summary().stepsAdded()).isEqualTo(0);
        assertThat(diff.summary().stepsRemoved()).isEqualTo(0);
        assertThat(diff.summary().stepsModified()).isEqualTo(0);
    }

    @Test
    @DisplayName("Retool-style Pre-Promotion Diff: Handles first-time promotion for new agent without prod head")
    void testPrePromotionDiffFirstTimeDeploy() {
        StepDef step1 = new StepDef("step1", "FAST_CHEAP", "Prompt 1", List.of(), 30);
        AgentSpec newAgentSpec = createSpec("brand-new-agent", "0.1.0", "Brand new instructions", List.of(step1));
        gitopsService.deployToDev("feature-initial", newAgentSpec);

        ResponseEntity<?> res = gitopsController.getAgentDiff("brand-new-agent", "feature-initial", "main", "default-tenant");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);

        var diff = (GitOpsController.AgentSpecDiff) res.getBody();
        assertThat(diff.targetVersion()).isEqualTo("NONE");
        assertThat(diff.hasChanges()).isTrue();
        assertThat(diff.summary().stepsAdded()).isEqualTo(1);
        assertThat(diff.diffLines()).allMatch(l -> l.startsWith("+ "));
    }
}

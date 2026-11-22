package com.agentplatform.gitops;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GitAgentSyncServiceTest {

    private InMemoryStorage storage;
    private GitOpsSyncService gitopsService;
    private AgentSASTAnalyzer sastAnalyzer;
    private GitAgentSyncService syncService;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        gitopsService = new GitOpsSyncService();
        sastAnalyzer = new AgentSASTAnalyzer();
        syncService = new GitAgentSyncService(
            storage,
            gitopsService,
            sastAnalyzer,
            "../agents",
            "dev",
            "main"
        );
    }

    @Test
    @DisplayName("Should sync agents from Git into in-memory storage for dev branch")
    void shouldSyncAgentsFromGitForDev() {
        GitAgentSyncService.GitSyncReport report = syncService.syncFromGit("dev", "dev");

        assertThat(report.success()).isTrue();
        assertThat(report.branch()).isEqualTo("dev");
        assertThat(report.environment()).isEqualTo("dev");
        assertThat(report.agentsLoaded()).isGreaterThanOrEqualTo(5);
        assertThat(report.errors()).isEmpty();

        List<AgentSpec> allSpecs = storage.listAllSpecs("default-tenant");
        assertThat(allSpecs).isNotEmpty();
        assertThat(allSpecs).anyMatch(s -> s.metadata().name().equals("customer-support-agent"));
        assertThat(allSpecs).anyMatch(s -> s.metadata().name().equals("finance-tax-agent"));
        assertThat(allSpecs).anyMatch(s -> s.metadata().name().equals("code-review-agent"));
        assertThat(allSpecs).anyMatch(s -> s.metadata().name().equals("devops-sre-agent"));
        assertThat(allSpecs).anyMatch(s -> s.metadata().name().equals("security-guard-agent"));
    }

    @Test
    @DisplayName("Should sync agents from Git into in-memory storage for prod branch")
    void shouldSyncAgentsFromGitForProd() {
        GitAgentSyncService.GitSyncReport report = syncService.syncFromGit("main", "prod");

        assertThat(report.success()).isTrue();
        assertThat(report.branch()).isEqualTo("main");
        assertThat(report.environment()).isEqualTo("prod");
        assertThat(report.agentsLoaded()).isGreaterThanOrEqualTo(5);

        // Verify prod heads are set
        assertThat(gitopsService.getProdHead("customer-support-agent")).isPresent();
        assertThat(gitopsService.getProdHead("finance-tax-agent")).isPresent();
    }

    @Test
    @DisplayName("Should resolve configurable dev and prod branches")
    void shouldResolveConfigurableBranches() {
        assertThat(syncService.getDevBranch()).isEqualTo("dev");
        assertThat(syncService.getProdBranch()).isEqualTo("main");
    }
}

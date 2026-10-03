package com.agentplatform.lifecycle;

import com.agentplatform.spec.model.AgentSpec;
import org.jspecify.annotations.Nullable;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GitOps Synchronization & Concurrency Service.
 * Implements Git-like first-to-prod concurrency in a single cluster with logical environment separation.
 * When multiple users develop an agent in parallel in Dev, the first to promote to Prod wins;
 * subsequent promotions are blocked with a conflict until they rebase Prod into their Dev branch.
 */
public class GitOpsSyncService {

    public record ProdHead(
        String agentName,
        String currentVersion,
        String commitSha,
        Instant deployedAt
    ) {}

    private final Map<String, ProdHead> prodHeads = new ConcurrentHashMap<>();
    private final Map<String, Map<String, AgentSpec>> devBranches = new ConcurrentHashMap<>();
    private final @Nullable PreDeploymentHealthValidator healthValidator;
    private final String defaultTenantId;

    public GitOpsSyncService() {
        this(null, "default-tenant");
    }

    public GitOpsSyncService(@Nullable PreDeploymentHealthValidator healthValidator) {
        this(healthValidator, "default-tenant");
    }

    public GitOpsSyncService(@Nullable PreDeploymentHealthValidator healthValidator, String defaultTenantId) {
        this.healthValidator = healthValidator;
        this.defaultTenantId = defaultTenantId;
    }

    /**
     * Initializes or sets the active production version head.
     */
    public void setProdHead(String agentName, String version, String commitSha) {
        prodHeads.put(agentName, new ProdHead(agentName, version, commitSha, Instant.now()));
    }

    public Optional<ProdHead> getProdHead(String agentName) {
        return Optional.ofNullable(prodHeads.get(agentName));
    }

    /**
     * Deploys an agent specification to the Dev environment under a user/feature branch.
     * Allows multiple developers to test their changes in parallel without interfering.
     */
    public void deployToDev(String branchName, AgentSpec spec) {
        String agentName = spec.metadata().name();
        devBranches.computeIfAbsent(agentName, k -> new ConcurrentHashMap<>()).put(branchName, spec);
    }

    public Optional<AgentSpec> getDevBranch(String agentName, String branchName) {
        Map<String, AgentSpec> branches = devBranches.get(agentName);
        if (branches == null) return Optional.empty();
        return Optional.ofNullable(branches.get(branchName));
    }

    /**
     * Attempts to promote a Dev branch to Production using atomic Fast-Forward concurrency control.
     *
     * @param agentName Name of the agent.
     * @param branchName Dev branch name requesting promotion.
     * @return The updated ProdHead.
     * @throws PromotionConflictException If production has advanced since the dev branch was created.
     */
    public synchronized ProdHead promoteToProd(String agentName, String branchName) throws PromotionConflictException {
        AgentSpec devSpec = getDevBranch(agentName, branchName).orElseThrow(() ->
            new IllegalArgumentException("Dev branch not found: " + branchName)
        );

        ProdHead currentProd = prodHeads.get(agentName);

        // If production has an active version, enforce fast-forward check:
        if (currentProd != null) {
            String candidateBase = devSpec.metadata().baseVersion();
            if (candidateBase == null || !candidateBase.equals(currentProd.currentVersion())) {
                throw new PromotionConflictException(String.format(
                    "Promotion Conflict (First-to-Prod Lock): Production has advanced to version '%s' (deployed at %s). " +
                    "Your branch '%s' is based on version '%s'. " +
                    "You must rebase production changes into your dev branch, re-test in dev, and try again.",
                    currentProd.currentVersion(), currentProd.deployedAt(), branchName, candidateBase
                ));
            }
        }

        // Enforce pre-deployment health and connectivity validation
        if (healthValidator != null) {
            PreDeploymentHealthValidator.HealthValidationReport report =
                healthValidator.validateAll(devSpec, defaultTenantId);
            if (!report.allHealthy()) {
                throw new PreDeploymentHealthValidationException(
                    String.format(
                        "Pre-deployment health validation failed for agent '%s' on branch '%s': %d of %d tools unhealthy",
                        agentName, branchName, (report.totalProbed() - report.healthyCount()), report.totalProbed()
                    ),
                    report
                );
            }
        }

        // Atomic CAS update of production head
        ProdHead newHead = new ProdHead(
            agentName,
            devSpec.metadata().version(),
            "sha_" + devSpec.metadata().version().hashCode(),
            Instant.now()
        );
        prodHeads.put(agentName, newHead);
        return newHead;
    }

    /**
     * Rebases the latest Production spec into a Dev branch.
     * Simulates git rebase / git merge main into dev branch.
     */
    public AgentSpec rebaseDevBranch(String agentName, String branchName) {
        ProdHead currentProd = prodHeads.get(agentName);
        if (currentProd == null) {
            throw new IllegalStateException("Cannot rebase: no production head exists for " + agentName);
        }

        AgentSpec currentDev = getDevBranch(agentName, branchName).orElseThrow(() ->
            new IllegalArgumentException("Dev branch not found: " + branchName)
        );

        // Update baseVersion to point to current production head
        AgentSpec rebasedSpec = new AgentSpec(
            currentDev.apiVersion(),
            currentDev.kind(),
            new com.agentplatform.spec.model.MetadataDef(
                currentDev.metadata().name(),
                currentDev.metadata().version(),
                currentProd.currentVersion(), // Rebased baseVersion!
                "dev",
                currentDev.metadata().author(),
                currentDev.metadata().description(),
                currentDev.metadata().tags()
            ),
            currentDev.rbac(),
            currentDev.modelClasses(),
            currentDev.steps(),
            currentDev.caching(),
            currentDev.compaction(),
            currentDev.tools(),
            currentDev.verification(),
            currentDev.telemetry()
        );

        deployToDev(branchName, rebasedSpec);
        return rebasedSpec;
    }
}

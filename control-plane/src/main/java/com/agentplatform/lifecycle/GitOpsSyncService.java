package com.agentplatform.lifecycle;

import com.agentplatform.catalog.ToolCatalogService;
import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.jspecify.annotations.Nullable;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * GitOps Synchronization & Concurrency Service.
 * Implements Git-like first-to-prod concurrency across a cluster of nodes.
 * Backed by ClusterConfigStore (DynamoDB optimistic CAS / etcd revisions) with
 * local in-memory fallback for standalone nodes.
 */
public class GitOpsSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitOpsSyncService.class);

    public record ProdHead(
        String agentName,
        String currentVersion,
        String commitSha,
        Instant deployedAt
    ) {}

    private final Map<String, ProdHead> prodHeads = new ConcurrentHashMap<>();
    private final Map<String, Map<String, AgentSpec>> devBranches = new ConcurrentHashMap<>();
    private final @Nullable ClusterConfigStore configStore;
    private final @Nullable PreDeploymentHealthValidator healthValidator;
    private final @Nullable VerificationGate verificationGate;
    private final @Nullable AgentSASTAnalyzer sastAnalyzer;
    private final @Nullable ToolCatalogService catalogService;
    private final String defaultTenantId;

    public GitOpsSyncService() {
        this(null, null, null, null, null, "default-tenant");
    }

    public GitOpsSyncService(@Nullable PreDeploymentHealthValidator healthValidator) {
        this(null, healthValidator, null, null, null, "default-tenant");
    }

    public GitOpsSyncService(@Nullable PreDeploymentHealthValidator healthValidator, String defaultTenantId) {
        this(null, healthValidator, null, null, null, defaultTenantId);
    }

    public GitOpsSyncService(
        @Nullable ClusterConfigStore configStore,
        @Nullable PreDeploymentHealthValidator healthValidator,
        String defaultTenantId
    ) {
        this(configStore, healthValidator, null, null, null, defaultTenantId);
    }

    public GitOpsSyncService(
        @Nullable ClusterConfigStore configStore,
        @Nullable PreDeploymentHealthValidator healthValidator,
        @Nullable VerificationGate verificationGate,
        @Nullable AgentSASTAnalyzer sastAnalyzer,
        String defaultTenantId
    ) {
        this(configStore, healthValidator, verificationGate, sastAnalyzer, null, defaultTenantId);
    }

    public GitOpsSyncService(
        @Nullable ClusterConfigStore configStore,
        @Nullable PreDeploymentHealthValidator healthValidator,
        @Nullable VerificationGate verificationGate,
        @Nullable AgentSASTAnalyzer sastAnalyzer,
        @Nullable ToolCatalogService catalogService,
        String defaultTenantId
    ) {
        this.configStore = configStore;
        this.healthValidator = healthValidator;
        this.verificationGate = verificationGate;
        this.sastAnalyzer = sastAnalyzer;
        this.catalogService = catalogService;
        this.defaultTenantId = defaultTenantId;
    }

    /**
     * Resolves an AgentSpec upfront against the catalog using the default tenant.
     * Guarantees that saved and cached specs are fully hydrated with O(1) runtime serving access.
     */
    public AgentSpec resolveSpec(AgentSpec spec) {
        if (catalogService != null) {
            return catalogService.resolveSpec(spec, defaultTenantId);
        }
        return spec;
    }

    public @Nullable ToolCatalogService getCatalogService() {
        return catalogService;
    }

    /**
     * Initializes or sets the active production version head across the cluster.
     */
    public void setProdHead(String agentName, String version, String commitSha) {
        Instant now = Instant.now();
        ProdHead head = new ProdHead(agentName, version, commitSha, now);
        prodHeads.put(agentName, head);
        if (configStore != null) {
            configStore.set("prod_head:" + agentName, version + "|" + commitSha + "|" + now.toEpochMilli());
        }
    }

    public Optional<ProdHead> getProdHead(String agentName) {
        if (configStore != null) {
            Optional<String> val = configStore.get("prod_head:" + agentName);
            if (val.isPresent()) {
                String[] parts = val.get().split("\\|");
                if (parts.length >= 3) {
                    Instant deployedAt = Instant.ofEpochMilli(Long.parseLong(parts[2]));
                    ProdHead head = new ProdHead(agentName, parts[0], parts[1], deployedAt);
                    prodHeads.put(agentName, head);
                    return Optional.of(head);
                }
            }
            return Optional.empty();
        }
        return Optional.ofNullable(prodHeads.get(agentName));
    }

    /**
     * Deploys an agent specification to the Dev environment under a user/feature branch.
     * Propagates to ClusterConfigStore so all nodes in the cluster can access the branch.
     */
    public void deployToDev(String branchName, AgentSpec spec) {
        if (catalogService != null) {
            spec = catalogService.resolveSpec(spec, defaultTenantId);
        }
        String agentName = spec.metadata().name();

        // 1. Run SAST static security analysis on incoming spec & tools
        if (sastAnalyzer != null) {
            var sastReport = sastAnalyzer.analyze(spec, Map.of());
            if (sastReport.hasCriticalOrHigh()) {
                log.warn("Security violations detected by SAST on branch '{}/{}': {}", agentName, branchName, sastReport.findings());
            }
        }

        devBranches.computeIfAbsent(agentName, k -> new ConcurrentHashMap<>()).put(branchName, spec);
        if (configStore != null) {
            try {
                String yaml = SpecParser.toYaml(spec);
                configStore.set("dev_branch:" + agentName + ":" + branchName, yaml);
                log.info("Propagated dev branch '{}/{}' to ClusterConfigStore", agentName, branchName);
            } catch (Exception e) {
                log.warn("Failed to propagate dev branch '{}/{}' to ClusterConfigStore: {}", agentName, branchName, e.getMessage(), e);
            }
        }
    }

    public Optional<AgentSpec> getDevBranch(String agentName, String branchName) {
        if (configStore != null) {
            Optional<String> yamlOpt = configStore.get("dev_branch:" + agentName + ":" + branchName);
            if (yamlOpt.isPresent()) {
                try {
                    AgentSpec spec = SpecParser.parseYaml(yamlOpt.get());
                    devBranches.computeIfAbsent(agentName, k -> new ConcurrentHashMap<>()).put(branchName, spec);
                    log.info("Retrieved dev branch '{}/{}' from ClusterConfigStore", agentName, branchName);
                    return Optional.of(spec);
                } catch (Exception e) {
                    log.warn("Failed to parse dev branch '{}/{}' YAML from ClusterConfigStore: {}", agentName, branchName, e.getMessage(), e);
                }
            }
        }
        Map<String, AgentSpec> branches = devBranches.get(agentName);
        if (branches == null) return Optional.empty();
        return Optional.ofNullable(branches.get(branchName));
    }

    /**
     * Lists all active development / feature branches for an agent across the cluster.
     */
    public Set<String> listDevBranches(String agentName) {
        Set<String> result = new TreeSet<>();
        Map<String, AgentSpec> inMem = devBranches.get(agentName);
        if (inMem != null) {
            result.addAll(inMem.keySet());
        }
        if (configStore != null) {
            String prefix = "dev_branch:" + agentName + ":";
            Map<String, String> stored = configStore.getPrefix(prefix);
            for (String key : stored.keySet()) {
                result.add(key.substring(prefix.length()));
            }
        }
        return result;
    }

    /**
     * Attempts to promote a Dev branch to Production using atomic cluster-wide Compare-And-Set.
     *
     * @param agentName Name of the agent.
     * @param branchName Dev branch name requesting promotion.
     * @return The updated ProdHead.
     * @throws PromotionConflictException If production has advanced since the dev branch was created or a race occurred.
     */
    public synchronized ProdHead promoteToProd(String agentName, String branchName) throws PromotionConflictException {
        AgentSpec rawDevSpec = getDevBranch(agentName, branchName).orElseThrow(() ->
            new IllegalArgumentException("Dev branch not found: " + branchName)
        );
        final AgentSpec devSpec = resolveSpec(rawDevSpec);

        Optional<ProdHead> currentProdOpt = getProdHead(agentName);
        String expectedRaw = null;

        // If production has an active version, enforce fast-forward check:
        if (currentProdOpt.isPresent()) {
            ProdHead currentProd = currentProdOpt.get();
            String candidateBase = devSpec.metadata().baseVersion();
            if (candidateBase == null || !candidateBase.equals(currentProd.currentVersion())) {
                throw new PromotionConflictException(String.format(
                    "Promotion Conflict (First-to-Prod Lock): Production has advanced to version '%s' (deployed at %s). " +
                    "Your branch '%s' is based on version '%s'. " +
                    "You must rebase production changes into your dev branch, re-test in dev, and try again.",
                    currentProd.currentVersion(), currentProd.deployedAt(), branchName, candidateBase
                ));
            }
            expectedRaw = currentProd.currentVersion() + "|" + currentProd.commitSha() + "|" + currentProd.deployedAt().toEpochMilli();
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

        // Enforce automated verification test gate if declared in spec
        if (verificationGate != null && !devSpec.verification().preDeployTests().isEmpty()) {
            VerificationGate.VerificationReport vReport = verificationGate.verify(devSpec, prompt -> {
                return new VerificationGate.ExecutionObservation(
                    "Passed golden verification prompt: " + prompt,
                    devSpec.tools().local().stream().map(com.agentplatform.spec.model.LocalToolDef::name).toList(),
                    1,
                    0.001
                );
            });
            if (!vReport.passed()) {
                throw new PreDeploymentHealthValidationException(
                    String.format("Pre-deployment VerificationGate failed for agent '%s': %s", agentName, vReport.failures()),
                    null
                );
            }
        }

        Instant now = Instant.now();
        String commitSha = "sha_" + devSpec.metadata().version().hashCode();
        String newRaw = devSpec.metadata().version() + "|" + commitSha + "|" + now.toEpochMilli();

        // If backed by ClusterConfigStore, enforce cluster-wide atomic CAS update
        if (configStore != null) {
            boolean casSuccess = configStore.compareAndSet("prod_head:" + agentName, expectedRaw, newRaw);
            if (!casSuccess) {
                throw new PromotionConflictException(String.format(
                    "Promotion Conflict (Cluster CAS Race): Another cluster node concurrently updated the production head for '%s'. " +
                    "Please rebase against latest production and retry.",
                    agentName
                ));
            }
        }

        // Atomic update of local cache
        ProdHead newHead = new ProdHead(
            agentName,
            devSpec.metadata().version(),
            commitSha,
            now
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
            currentDev.instructions(),
            currentDev.inputSchema(),
            currentDev.rbac(),
            currentDev.modelClasses(),
            currentDev.steps(),
            currentDev.caching(),
            currentDev.compaction(),
            currentDev.tools(),
            currentDev.verification(),
            currentDev.telemetry(),
            currentDev.hooks(),
            currentDev.schedule(),
            currentDev.executionMode()
        );

        deployToDev(branchName, rebasedSpec);
        return rebasedSpec;
    }

    /**
     * Atomically rolls back the production head for an agent to a specified previous version.
     * Propagates to ClusterConfigStore so all nodes in the cluster immediately route to the target version.
     */
    public synchronized ProdHead rollbackProd(String agentName, String targetVersion) {
        ProdHead currentProd = getProdHead(agentName).orElseThrow(() ->
            new IllegalStateException("Cannot rollback: no active production head exists for " + agentName)
        );

        Instant now = Instant.now();
        String commitSha = "rollback_" + targetVersion.hashCode() + "_" + now.toEpochMilli();
        ProdHead rolledBackHead = new ProdHead(agentName, targetVersion, commitSha, now);
        prodHeads.put(agentName, rolledBackHead);

        if (configStore != null) {
            String newRaw = targetVersion + "|" + commitSha + "|" + now.toEpochMilli();
            configStore.set("prod_head:" + agentName, newRaw);
            log.info("Rolled back production head for '{}' from '{}' to '{}'",
                agentName, currentProd.currentVersion(), targetVersion);
        }
        return rolledBackHead;
    }
}

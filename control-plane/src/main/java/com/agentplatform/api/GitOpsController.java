package com.agentplatform.api;

import com.agentplatform.analytics.ClickHouseRunResultConsumer;
import com.agentplatform.messaging.AgentSnapshotRecord;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.lifecycle.CanaryTrafficManager;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.gitops.GitAgentSyncService;
import com.agentplatform.gitops.GitAgentSyncService.GitSyncReport;
import com.agentplatform.gitops.GitPromotionAuditService;
import com.agentplatform.gitops.MultiTenantGitOpsService;
import com.agentplatform.gitops.MultiTenantGitOpsService.GitOpsWebhookResult;
import com.agentplatform.gitops.PromotionApprovalService;
import com.agentplatform.gitops.PromotionRequest;
import com.agentplatform.gitops.PromotionRequest.PromotionStatus;
import com.agentplatform.gitops.TenantGitRepoConfig;
import com.agentplatform.gitops.TenantGitRepoRegistry;
import com.agentplatform.notification.EnterpriseNotificationService;
import com.agentplatform.notification.NotificationEvent;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.PreDeploymentHealthValidationException;
import com.agentplatform.lifecycle.PromotionConflictException;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.spec.parser.SpecParser;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * Universal GitOps & Declarative Agent Lifecycle Controller.
 * Connects Git repositories directly to in-memory & Redis cache with
 * First-to-Prod concurrency.
 */
@RestController
@RequestMapping("/v1")
public class GitOpsController {

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final GitAgentSyncService gitAgentSyncService;
    private final TenantGitRepoRegistry gitRepoRegistry;
    private final MultiTenantGitOpsService multiTenantGitOpsService;
    private final GitPromotionAuditService gitPromotionAuditService;
    private final @Nullable ClickHouseRunResultConsumer clickHouseConsumer;
    private final @Nullable SessionRouter sessionRouter;
    private final @Nullable RunResultPublisher runResultPublisher;
    private final @Nullable S3ClaimCheckStore s3ClaimCheckStore;
    private final PromotionApprovalService promotionApprovalService;
    private final @Nullable EnterpriseNotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired
    public GitOpsController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            GitAgentSyncService gitAgentSyncService,
            TenantGitRepoRegistry gitRepoRegistry,
            MultiTenantGitOpsService multiTenantGitOpsService,
            GitPromotionAuditService gitPromotionAuditService,
            @Nullable ClickHouseRunResultConsumer clickHouseConsumer,
            @Nullable SessionRouter sessionRouter,
            @Nullable RunResultPublisher runResultPublisher,
            @Nullable S3ClaimCheckStore s3ClaimCheckStore,
            @Nullable PromotionApprovalService promotionApprovalService,
            @Nullable EnterpriseNotificationService notificationService) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.gitAgentSyncService = gitAgentSyncService;
        this.gitRepoRegistry = gitRepoRegistry;
        this.multiTenantGitOpsService = multiTenantGitOpsService;
        this.gitPromotionAuditService = gitPromotionAuditService;
        this.clickHouseConsumer = clickHouseConsumer;
        this.sessionRouter = sessionRouter;
        this.runResultPublisher = runResultPublisher;
        this.s3ClaimCheckStore = s3ClaimCheckStore;
        this.promotionApprovalService = promotionApprovalService != null
                ? promotionApprovalService
                : new PromotionApprovalService(null);
        this.notificationService = notificationService;
    }

    public GitOpsController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            GitAgentSyncService gitAgentSyncService,
            TenantGitRepoRegistry gitRepoRegistry,
            MultiTenantGitOpsService multiTenantGitOpsService,
            GitPromotionAuditService gitPromotionAuditService,
            @Nullable ClickHouseRunResultConsumer clickHouseConsumer,
            @Nullable SessionRouter sessionRouter,
            @Nullable RunResultPublisher runResultPublisher,
            @Nullable S3ClaimCheckStore s3ClaimCheckStore,
            @Nullable PromotionApprovalService promotionApprovalService) {
        this(agentRepo, gitopsService, gitAgentSyncService, gitRepoRegistry, multiTenantGitOpsService,
                gitPromotionAuditService, clickHouseConsumer, sessionRouter, runResultPublisher, s3ClaimCheckStore, promotionApprovalService, null);
    }

    public GitOpsController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            GitAgentSyncService gitAgentSyncService,
            TenantGitRepoRegistry gitRepoRegistry,
            MultiTenantGitOpsService multiTenantGitOpsService,
            GitPromotionAuditService gitPromotionAuditService,
            @Nullable ClickHouseRunResultConsumer clickHouseConsumer,
            @Nullable SessionRouter sessionRouter,
            @Nullable RunResultPublisher runResultPublisher,
            @Nullable S3ClaimCheckStore s3ClaimCheckStore) {
        this(agentRepo, gitopsService, gitAgentSyncService, gitRepoRegistry, multiTenantGitOpsService,
                gitPromotionAuditService, clickHouseConsumer, sessionRouter, runResultPublisher, s3ClaimCheckStore, null);
    }

    public GitOpsController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            GitAgentSyncService gitAgentSyncService,
            TenantGitRepoRegistry gitRepoRegistry,
            MultiTenantGitOpsService multiTenantGitOpsService,
            GitPromotionAuditService gitPromotionAuditService,
            @Nullable ClickHouseRunResultConsumer clickHouseConsumer) {
        this(agentRepo, gitopsService, gitAgentSyncService, gitRepoRegistry, multiTenantGitOpsService,
                gitPromotionAuditService, clickHouseConsumer, null, null, null, null);
    }

    public GitOpsController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            GitAgentSyncService gitAgentSyncService,
            TenantGitRepoRegistry gitRepoRegistry,
            MultiTenantGitOpsService multiTenantGitOpsService,
            GitPromotionAuditService gitPromotionAuditService) {
        this(agentRepo, gitopsService, gitAgentSyncService, gitRepoRegistry, multiTenantGitOpsService,
                gitPromotionAuditService, null, null, null, null, null);
    }

    public record AgentDto(
            String id,
            String name,
            String version,
            String environment,
            String description,
            @Nullable String instructions,
            @Nullable Map<String, Object> inputSchema,
            String ownerGroup,
            List<String> allowedGroups,
            List<String> allowedUsers,
            boolean requireApprovalToDeploy,
            List<String> tags,
            Map<String, String> modelClasses,
            Map<String, ModelClassDef> modelConfigs,
            List<String> tools,
            List<Map<String, Object>> mcpServers,
            List<Map<String, Object>> customTools,
            List<Map<String, Object>> steps,
            String yamlContent,
            @Nullable String gitCommitSha,
            @Nullable String gitBranch,
            @Nullable String deployedAt) {
    }

    /**
     * Lists all loaded declarative agents from in-memory / Redis cache.
     */
    @GetMapping("/agents")
    public ResponseEntity<List<AgentDto>> listAgents(
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
        List<AgentSpec> specs = agentRepo.listAllSpecs(resolvedTenant);

        Map<String, AgentSpec> latestByName = new LinkedHashMap<>();
        for (AgentSpec spec : specs) {
            String name = spec.metadata().name();
            if (!latestByName.containsKey(name)) {
                latestByName.put(name, spec);
            }
        }

        List<AgentDto> dtos = new ArrayList<>();
        for (AgentSpec spec : latestByName.values()) {
            dtos.add(toAgentDto(spec));
        }

        return ResponseEntity.ok(dtos);
    }

    /**
     * Retrieves a single declarative agent definition from in-memory / Redis cache.
     */
    @GetMapping("/agents/{name}")
    public ResponseEntity<AgentDto> getAgent(
            @PathVariable("name") String agentName,
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";

        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");

        Optional<AgentSpec> specOpt = agentRepo.getSpec(resolvedTenant, agentName, activeProdVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        if (specOpt.isEmpty()) {
            List<AgentSpec> all = agentRepo.listAllSpecs(resolvedTenant);
            specOpt = all.stream().filter(s -> s.metadata().name().equalsIgnoreCase(agentName)).findFirst();
        }

        return specOpt.map(spec -> ResponseEntity.ok(toAgentDto(spec)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Triggers an on-demand sync from Git repository definitions directly into
     * in-memory & Redis cache.
     */
    @PostMapping("/git/sync")
    public ResponseEntity<GitSyncReport> syncFromGit(
            @RequestParam(value = "branch", required = false) @Nullable String branch,
            @RequestParam(value = "environment", required = false) @Nullable String environment) {
        GitSyncReport report = gitAgentSyncService.syncFromGit(branch, environment);
        return ResponseEntity.ok(report);
    }

    /**
     * Backward-compatible Dev -> Prod Promotion Endpoint overload (default operator caller).
     */
    public ResponseEntity<?> promoteAgent(String agentName, String branchName) {
        return promoteAgent(agentName, branchName, "operator", null, "default-tenant");
    }

    /**
     * Dev -> Prod Promotion Endpoint with health checks, verification, and Maker-Checker enforcement.
     * If the agent spec declares {@code requireApprovalToDeploy: true}, this endpoint initiates a
     * {@link PromotionRequest} in {@code PENDING_APPROVAL} status, requiring sign-off by a Code Owner
     * or Platform Admin (Separation of Duties).
     */
    @PostMapping("/agents/{name}/promote")
    public ResponseEntity<?> promoteAgent(
            @PathVariable("name") String agentName,
            @RequestParam("branch") String branchName,
            @RequestHeader(name = "X-User-Id", required = false, defaultValue = "operator") String userId,
            @RequestHeader(name = "X-User-Groups", required = false) @Nullable String userGroupsHeader,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        try {
            Optional<AgentSpec> devSpecOpt = gitopsService.getDevBranch(agentName, branchName);
            if (devSpecOpt.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of(
                        "error", "DEV_BRANCH_NOT_FOUND",
                        "message", "Dev branch not found: " + branchName));
            }
            AgentSpec devSpec = devSpecOpt.get();

            boolean requiresApproval = devSpec.rbac() != null && devSpec.rbac().requireApprovalToDeploy();
            if (requiresApproval) {
                // 1. Enforce First-to-Prod CAS check upfront before creating approval request
                Optional<GitOpsSyncService.ProdHead> currentProdOpt = gitopsService.getProdHead(agentName);
                if (currentProdOpt.isPresent()) {
                    String candidateBase = devSpec.metadata().baseVersion();
                    if (candidateBase == null || !candidateBase.equals(currentProdOpt.get().currentVersion())) {
                        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                                "error", "PROMOTION_CONFLICT",
                                "message", String.format(
                                        "Promotion Conflict (First-to-Prod Lock): Production has advanced to version '%s'. " +
                                        "Your branch '%s' is based on version '%s'. You must rebase production changes into your dev branch, re-test, and try again.",
                                        currentProdOpt.get().currentVersion(), branchName, candidateBase)));
                    }
                }

                // 2. Generate diff against current production baseline
                Optional<AgentSpec> prodSpecOpt = Optional.empty();
                if (currentProdOpt.isPresent()) {
                    prodSpecOpt = agentRepo.getSpec(tenantId, agentName, currentProdOpt.get().currentVersion());
                    if (prodSpecOpt.isEmpty()) {
                        prodSpecOpt = gitopsService.getDevBranch(agentName, "main");
                    }
                }
                String diff = computeSpecDiffString(devSpec, prodSpecOpt.orElse(null));

                // 3. Create PromotionRequest in PENDING_APPROVAL status
                List<String> makerGroups = parseGroups(userGroupsHeader);
                PromotionRequest req = promotionApprovalService.createRequest(
                        tenantId,
                        agentName,
                        branchName,
                        devSpec.metadata().version(),
                        userId,
                        makerGroups,
                        diff,
                        null);

                if (notificationService != null) {
                    NotificationEvent evt = NotificationEvent.promotionRequested(
                            tenantId,
                            agentName,
                            branchName,
                            devSpec.metadata().version(),
                            userId,
                            devSpec.rbac().ownerGroup(),
                            req.id(),
                            "/#gitops?agent=" + agentName + "&req=" + req.id(),
                            Map.of("candidateBranch", branchName)
                    );
                    notificationService.notifyEvent(tenantId, devSpec, evt);
                }

                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("status", "PENDING_APPROVAL");
                resp.put("requestId", req.id());
                resp.put("agentName", agentName);
                resp.put("candidateBranch", branchName);
                resp.put("candidateVersion", devSpec.metadata().version());
                resp.put("makerId", userId);
                resp.put("makerGroups", makerGroups);
                resp.put("requestedAt", req.requestedAt().toString());
                resp.put("ownerGroup", devSpec.rbac().ownerGroup() != null ? devSpec.rbac().ownerGroup() : "unspecified");
                resp.put("message", "Promotion request submitted. Awaiting sign-off from Code Owner (" +
                        (devSpec.rbac().ownerGroup() != null ? devSpec.rbac().ownerGroup() : "any") +
                        ") or Platform Admin.");
                return ResponseEntity.status(HttpStatus.ACCEPTED).body(resp);
            }

            // Direct promotion when requireApprovalToDeploy is false
            return executePromotionAndRecord(tenantId, agentName, branchName, userId, "direct-promoter", null);
        } catch (PreDeploymentHealthValidationException e) {
            Map<String, Object> errBody = new LinkedHashMap<>();
            errBody.put("error", "PRE_DEPLOYMENT_HEALTH_CHECK_FAILED");
            errBody.put("message", e.getMessage() != null ? e.getMessage() : "Pre-deployment health validation failed");
            if (e.report() != null) {
                errBody.put("report", e.report());
            }
            return ResponseEntity.status(HttpStatus.FAILED_DEPENDENCY).body(errBody);
        } catch (PromotionConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "error", "PROMOTION_CONFLICT",
                    "message", e.getMessage()));
        }
    }

    /**
     * Approves a pending PromotionRequest (Checker step).
     * Enforces that checker != maker, and checker belongs to Code Owner group or platform-admin.
     */
    @PostMapping("/agents/{name}/promotions/{requestId}/approve")
    public ResponseEntity<?> approvePromotion(
            @PathVariable("name") String agentName,
            @PathVariable("requestId") String requestId,
            @RequestHeader(name = "X-User-Id", required = false, defaultValue = "admin") String checkerId,
            @RequestHeader(name = "X-User-Groups", required = false) @Nullable String checkerGroupsHeader,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId,
            @RequestBody(required = false) @Nullable Map<String, String> body) {
        try {
            List<String> checkerGroups = parseGroups(checkerGroupsHeader);
            String comment = body != null ? body.get("comment") : null;

            PromotionRequest req = promotionApprovalService.getRequest(tenantId, agentName, requestId)
                    .orElseThrow(() -> new IllegalArgumentException("Promotion request not found: " + requestId));

            AgentSpec candidateSpec = gitopsService.getDevBranch(agentName, req.candidateBranch())
                    .orElseThrow(() -> new IllegalArgumentException("Candidate branch spec not found: " + req.candidateBranch()));

            PromotionRequest approvedReq = promotionApprovalService.approve(
                    tenantId, agentName, requestId, checkerId, checkerGroups, comment, candidateSpec);

            if (notificationService != null) {
                NotificationEvent evt = NotificationEvent.promotionApproved(
                        tenantId,
                        agentName,
                        req.candidateBranch(),
                        candidateSpec.metadata().version(),
                        checkerId,
                        approvedReq.checkerRole() != null ? approvedReq.checkerRole() : "code-owner",
                        candidateSpec.rbac() != null ? candidateSpec.rbac().ownerGroup() : null,
                        "/#gitops?agent=" + agentName
                );
                notificationService.notifyEvent(tenantId, candidateSpec, evt);
            }

            return executePromotionAndRecord(
                    tenantId, agentName, req.candidateBranch(), checkerId, approvedReq.checkerRole(), requestId);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "NOT_FOUND", "message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "INVALID_STATE", "message", e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "FORBIDDEN", "message", e.getMessage()));
        } catch (PreDeploymentHealthValidationException e) {
            Map<String, Object> errBody = new LinkedHashMap<>();
            errBody.put("error", "PRE_DEPLOYMENT_HEALTH_CHECK_FAILED");
            errBody.put("message", e.getMessage() != null ? e.getMessage() : "Pre-deployment health validation failed");
            if (e.report() != null) {
                errBody.put("report", e.report());
            }
            return ResponseEntity.status(HttpStatus.FAILED_DEPENDENCY).body(errBody);
        } catch (PromotionConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "error", "PROMOTION_CONFLICT",
                    "message", e.getMessage()));
        }
    }

    /**
     * Rejects a pending PromotionRequest (Checker step).
     */
    @PostMapping("/agents/{name}/promotions/{requestId}/reject")
    public ResponseEntity<?> rejectPromotion(
            @PathVariable("name") String agentName,
            @PathVariable("requestId") String requestId,
            @RequestHeader(name = "X-User-Id", required = false, defaultValue = "admin") String checkerId,
            @RequestHeader(name = "X-User-Groups", required = false) @Nullable String checkerGroupsHeader,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId,
            @RequestBody(required = false) @Nullable Map<String, String> body) {
        try {
            List<String> checkerGroups = parseGroups(checkerGroupsHeader);
            String reason = body != null && body.containsKey("reason") ? body.get("reason") : "Rejected by reviewer";

            PromotionRequest req = promotionApprovalService.getRequest(tenantId, agentName, requestId)
                    .orElseThrow(() -> new IllegalArgumentException("Promotion request not found: " + requestId));

            AgentSpec candidateSpec = gitopsService.getDevBranch(agentName, req.candidateBranch())
                    .orElseThrow(() -> new IllegalArgumentException("Candidate branch spec not found: " + req.candidateBranch()));

            PromotionRequest rejected = promotionApprovalService.reject(
                    tenantId, agentName, requestId, checkerId, checkerGroups, reason, candidateSpec);

            if (notificationService != null) {
                NotificationEvent evt = NotificationEvent.promotionRejected(
                        tenantId,
                        agentName,
                        req.candidateBranch(),
                        candidateSpec.metadata().version(),
                        checkerId,
                        reason,
                        candidateSpec.rbac() != null ? candidateSpec.rbac().ownerGroup() : null,
                        "/#gitops?agent=" + agentName
                );
                notificationService.notifyEvent(tenantId, candidateSpec, evt);
            }

            return ResponseEntity.ok(rejected);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "NOT_FOUND", "message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "INVALID_STATE", "message", e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "FORBIDDEN", "message", e.getMessage()));
        }
    }

    /**
     * Lists all promotion requests for an agent.
     */
    @GetMapping("/agents/{name}/promotions")
    public ResponseEntity<List<PromotionRequest>> listPromotions(
            @PathVariable("name") String agentName,
            @RequestParam(value = "status", required = false) @Nullable PromotionStatus status,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        return ResponseEntity.ok(promotionApprovalService.listRequests(tenantId, agentName, status));
    }

    /**
     * Retrieves a single promotion request by ID.
     */
    @GetMapping("/agents/{name}/promotions/{requestId}")
    public ResponseEntity<?> getPromotion(
            @PathVariable("name") String agentName,
            @PathVariable("requestId") String requestId,
            @RequestParam(value = "tenantId", required = false, defaultValue = "default-tenant") String tenantId) {
        return promotionApprovalService.getRequest(tenantId, agentName, requestId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }

    /**
     * Lists all active development / feature branches for an agent across the cluster (Retool-style).
     */
    @GetMapping("/agents/{name}/branches")
    public ResponseEntity<Set<String>> listBranches(@PathVariable("name") String agentName) {
        return ResponseEntity.ok(gitopsService.listDevBranches(agentName));
    }

    private ResponseEntity<?> executePromotionAndRecord(
            String tenantId,
            String agentName,
            String branchName,
            @Nullable String checkerId,
            @Nullable String checkerRole,
            @Nullable String requestId) throws PreDeploymentHealthValidationException, PromotionConflictException {

        GitOpsSyncService.ProdHead newHead = gitopsService.promoteToProd(agentName, branchName);
        var release = gitPromotionAuditService.recordPromotion(
                agentName, newHead.currentVersion(), branchName, "main", newHead.commitSha());

        Optional<AgentSpec> devSpec = gitopsService.getDevBranch(agentName, branchName);
        String yaml = "";
        String ownerGroup = "engineering";
        List<String> allowedGroups = List.of();
        String classification = "INTERNAL";

        if (devSpec.isPresent()) {
            AgentSpec s = devSpec.get();
            try {
                yaml = SpecParser.toYaml(s);
            } catch (Exception ignored) {
            }
            if (s.rbac() != null) {
                ownerGroup = s.rbac().ownerGroup();
                allowedGroups = s.rbac().allowedGroups();
            }
            if (s.metadata().tags().contains("PUBLIC") || s.metadata().tags().contains("public")) {
                classification = "PUBLIC";
            }
        }

        devSpec.ifPresent(s -> {
            var prodMeta = new MetadataDef(
                    s.metadata().name(),
                    s.metadata().version(),
                    s.metadata().baseVersion(),
                    "prod",
                    s.metadata().author(),
                    s.metadata().description(),
                    s.metadata().tags(),
                    s.metadata().migrationPolicy()
            );
            agentRepo.saveSpec(tenantId, s.toBuilder().metadata(prodMeta).build());
        });

        AgentSnapshotRecord snapshot = new AgentSnapshotRecord(
                UUID.randomUUID().toString(),
                tenantId,
                agentName,
                newHead.currentVersion(),
                devSpec.map(s -> s.metadata().baseVersion()).orElse(null),
                newHead.commitSha(),
                checkerId != null ? checkerId : "operator",
                Instant.now(),
                yaml,
                ownerGroup,
                allowedGroups,
                classification);

        if (s3ClaimCheckStore != null && !yaml.isBlank()) {
            try {
                s3ClaimCheckStore.storePayload("snapshot:" + agentName + ":" + newHead.currentVersion(), yaml);
            } catch (Exception ignored) {
            }
        }

        if (runResultPublisher != null) {
            try {
                runResultPublisher.publishAgentSnapshot(snapshot);
            } catch (Exception ignored) {
            }
        }

        if (clickHouseConsumer != null) {
            clickHouseConsumer.consumeAgentSnapshot(snapshot);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", "PROMOTED");
        resp.put("agentName", newHead.agentName());
        resp.put("version", newHead.currentVersion());
        resp.put("commitSha", newHead.commitSha());
        resp.put("releaseTag", release.releaseTag());
        resp.put("deployedAt", newHead.deployedAt().toString());
        if (checkerId != null) {
            resp.put("checkerId", checkerId);
        }
        if (checkerRole != null) {
            resp.put("checkerRole", checkerRole);
        }
        if (requestId != null) {
            resp.put("requestId", requestId);
        }
        return ResponseEntity.ok(resp);
    }

    private List<String> parseGroups(@Nullable String groupsHeader) {
        if (groupsHeader == null || groupsHeader.isBlank()) {
            return List.of();
        }
        return Arrays.stream(groupsHeader.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private @Nullable String computeSpecDiffString(AgentSpec sourceSpec, @Nullable AgentSpec targetSpec) {
        try {
            String sourceYaml = SpecParser.toYaml(sourceSpec);
            if (targetSpec == null) {
                return "+ (New Candidate Spec)\n" + sourceYaml;
            }
            String targetYaml = SpecParser.toYaml(targetSpec);
            List<String> targetLines = Arrays.asList(targetYaml.split("\\R"));
            List<String> sourceLines = Arrays.asList(sourceYaml.split("\\R"));
            List<String> diffLines = computeLineDiff(targetLines, sourceLines);
            return String.join("\n", diffLines);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Deploy Spec to Dev Branch.
     */
    @PostMapping("/agents/{name}/dev")
    public ResponseEntity<?> deployToDev(
            @PathVariable("name") String agentName,
            @RequestParam("branch") String branchName,
            @RequestBody String yamlContent) {
        try {
            AgentSpec spec = SpecParser.parseYaml(yamlContent);
            gitopsService.deployToDev(branchName, spec);
            return ResponseEntity.ok(Map.of(
                    "status", "DEPLOYED_TO_DEV",
                    "agentName", agentName,
                    "branch", branchName,
                    "version", spec.metadata().version(),
                    "baseVersion", spec.metadata().baseVersion() != null ? spec.metadata().baseVersion() : "none"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "SPEC_PARSING_FAILED",
                    "message", e.getMessage() != null ? e.getMessage() : "Invalid YAML"));
        }
    }

    /**
     * Rebase Dev Branch against current Prod Head.
     */
    @PostMapping("/agents/{name}/rebase")
    public ResponseEntity<?> rebaseDevBranch(
            @PathVariable("name") String agentName,
            @RequestParam("branch") String branchName) {
        try {
            AgentSpec rebased = gitopsService.rebaseDevBranch(agentName, branchName);
            return ResponseEntity.ok(Map.of(
                    "status", "REBASED",
                    "agentName", agentName,
                    "branch", branchName,
                    "version", rebased.metadata().version(),
                    "newBaseVersion",
                    rebased.metadata().baseVersion() != null ? rebased.metadata().baseVersion() : ""));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "REBASE_FAILED",
                    "message", e.getMessage() != null ? e.getMessage() : "Rebase failed"));
        }
    }

    public record AgentSpecDiff(
            String agentName,
            String sourceBranch,
            String targetBranch,
            String sourceVersion,
            String targetVersion,
            boolean hasChanges,
            List<String> diffLines,
            DiffSummary summary) {
    }

    public record DiffSummary(
            int stepsAdded,
            int stepsRemoved,
            int stepsModified,
            boolean modelChanged,
            boolean instructionsChanged,
            boolean toolsChanged,
            boolean hooksChanged) {
    }

    /**
     * Pre-Promotion Visual Git Diff API (Retool-inspired).
     * Compares an agent specification on a feature/dev branch against the active
     * production baseline.
     */
    @GetMapping("/agents/{name}/diff")
    public ResponseEntity<?> getAgentDiff(
            @PathVariable("name") String agentName,
            @RequestParam(value = "sourceBranch", required = false) @Nullable String sourceBranch,
            @RequestParam(value = "targetBranch", required = false) @Nullable String targetBranch,
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId) {
        String resolvedTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
        String resolvedSourceBranch = (sourceBranch != null && !sourceBranch.isBlank()) ? sourceBranch : "dev";
        String resolvedTargetBranch = (targetBranch != null && !targetBranch.isBlank()) ? targetBranch : "main";

        // 1. Resolve source spec from dev branch or repo
        Optional<AgentSpec> sourceOpt = gitopsService.getDevBranch(agentName, resolvedSourceBranch);
        if (sourceOpt.isEmpty()) {
            sourceOpt = agentRepo.getSpec(resolvedTenant, agentName, resolvedSourceBranch);
        }
        if (sourceOpt.isEmpty()) {
            List<AgentSpec> all = agentRepo.listAllSpecs(resolvedTenant);
            sourceOpt = all.stream().filter(s -> s.metadata().name().equalsIgnoreCase(agentName)).findFirst();
        }

        if (sourceOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "SOURCE_SPEC_NOT_FOUND",
                    "message", "Source specification for agent '" + agentName + "' on branch '" + resolvedSourceBranch
                            + "' was not found."));
        }

        AgentSpec sourceSpec = sourceOpt.get();

        // 2. Resolve target production baseline spec
        Optional<AgentSpec> targetOpt = Optional.empty();
        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse(null);

        if (activeProdVersion != null) {
            targetOpt = agentRepo.getSpec(resolvedTenant, agentName, activeProdVersion);
        }
        if (targetOpt.isEmpty()) {
            targetOpt = gitopsService.getDevBranch(agentName, resolvedTargetBranch);
        }
        if (targetOpt.isEmpty() && activeProdVersion != null) {
            targetOpt = agentRepo.getSpec(resolvedTenant, agentName, "1.0.0");
        }

        if (targetOpt.isEmpty()) {
            try {
                String sourceYaml = SpecParser.toYaml(sourceSpec);
                List<String> lines = Arrays.stream(sourceYaml.split("\\R"))
                        .map(l -> "+ " + l)
                        .toList();
                boolean hasTools = sourceSpec.tools() != null && (!sourceSpec.tools().local().isEmpty() ||
                        !sourceSpec.tools().mcp().isEmpty() ||
                        !sourceSpec.tools().http().isEmpty() ||
                        !sourceSpec.tools().catalog().isEmpty());
                DiffSummary summary = new DiffSummary(
                        sourceSpec.steps().size(), 0, 0,
                        !sourceSpec.modelClasses().isEmpty(),
                        sourceSpec.instructions() != null,
                        hasTools,
                        sourceSpec.hooks() != null);
                return ResponseEntity.ok(new AgentSpecDiff(
                        agentName, resolvedSourceBranch, resolvedTargetBranch,
                        sourceSpec.metadata().version(), "NONE", true, lines, summary));
            } catch (Exception e) {
                return ResponseEntity.internalServerError().body(Map.of(
                        "error", "DIFF_GENERATION_FAILED",
                        "message", e.getMessage() != null ? e.getMessage() : "Unknown error"));
            }
        }

        AgentSpec targetSpec = targetOpt.get();

        try {
            String sourceYaml = SpecParser.toYaml(sourceSpec);
            String targetYaml = SpecParser.toYaml(targetSpec);

            List<String> targetLines = Arrays.asList(targetYaml.split("\\R"));
            List<String> sourceLines = Arrays.asList(sourceYaml.split("\\R"));

            List<String> diffLines = computeLineDiff(targetLines, sourceLines);
            boolean hasChanges = diffLines.stream().anyMatch(l -> l.startsWith("+ ") || l.startsWith("- "));

            Map<String, com.agentplatform.spec.model.StepDef> targetStepMap = new HashMap<>();
            for (var s : targetSpec.steps()) {
                targetStepMap.put(s.id(), s);
            }
            Map<String, com.agentplatform.spec.model.StepDef> sourceStepMap = new HashMap<>();
            for (var s : sourceSpec.steps()) {
                sourceStepMap.put(s.id(), s);
            }

            int stepsAdded = 0;
            int stepsRemoved = 0;
            int stepsModified = 0;

            for (var s : sourceSpec.steps()) {
                if (!targetStepMap.containsKey(s.id())) {
                    stepsAdded++;
                } else if (!targetStepMap.get(s.id()).equals(s)) {
                    stepsModified++;
                }
            }
            for (var s : targetSpec.steps()) {
                if (!sourceStepMap.containsKey(s.id())) {
                    stepsRemoved++;
                }
            }

            boolean modelChanged = !Objects.equals(sourceSpec.modelClasses(), targetSpec.modelClasses());
            boolean instructionsChanged = !Objects.equals(sourceSpec.instructions(), targetSpec.instructions());
            boolean toolsChanged = !Objects.equals(sourceSpec.tools(), targetSpec.tools());
            boolean hooksChanged = !Objects.equals(sourceSpec.hooks(), targetSpec.hooks());

            DiffSummary summary = new DiffSummary(
                    stepsAdded, stepsRemoved, stepsModified,
                    modelChanged, instructionsChanged, toolsChanged, hooksChanged);

            AgentSpecDiff diff = new AgentSpecDiff(
                    agentName, resolvedSourceBranch, resolvedTargetBranch,
                    sourceSpec.metadata().version(), targetSpec.metadata().version(),
                    hasChanges, diffLines, summary);

            return ResponseEntity.ok(diff);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of(
                    "error", "DIFF_GENERATION_FAILED",
                    "message", e.getMessage() != null ? e.getMessage() : "Failed to compute spec diff"));
        }
    }

    public static List<String> computeLineDiff(List<String> targetLines, List<String> sourceLines) {
        int m = targetLines.size();
        int n = sourceLines.size();
        int[][] dp = new int[m + 1][n + 1];

        for (int i = 0; i < m; i++) {
            for (int j = 0; j < n; j++) {
                if (targetLines.get(i).equals(sourceLines.get(j))) {
                    dp[i + 1][j + 1] = dp[i][j] + 1;
                } else {
                    dp[i + 1][j + 1] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }

        List<String> diff = new ArrayList<>();
        int i = m;
        int j = n;
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && targetLines.get(i - 1).equals(sourceLines.get(j - 1))) {
                diff.add("  " + targetLines.get(i - 1));
                i--;
                j--;
            } else if (j > 0 && (i == 0 || dp[i][j - 1] >= dp[i - 1][j])) {
                diff.add("+ " + sourceLines.get(j - 1));
                j--;
            } else if (i > 0) {
                diff.add("- " + targetLines.get(i - 1));
                i--;
            }
        }
        Collections.reverse(diff);
        return diff;
    }

    /**
     * Query Deployment Status for an Agent.
     */
    @GetMapping("/agents/{name}/deployments")
    public ResponseEntity<?> getDeployments(@PathVariable("name") String agentName) {
        Optional<GitOpsSyncService.ProdHead> prod = gitopsService.getProdHead(agentName);
        Map<String, @Nullable Object> response = new HashMap<>();
        response.put("agentName", agentName);
        if (prod.isPresent()) {
            response.put("prodHead", Map.of(
                    "version", prod.get().currentVersion(),
                    "commitSha", prod.get().commitSha(),
                    "deployedAt", prod.get().deployedAt().toString()));
        } else {
            response.put("prodHead", null);
        }
        return ResponseEntity.ok(response);
    }

    /**
     * Configure Canary Traffic Routing for an agent.
     */
    @PostMapping("/agents/{name}/canary")
    public ResponseEntity<?> setCanaryTraffic(
            @PathVariable("name") String agentName,
            @RequestParam("weight") double weight,
            @RequestParam(value = "candidate", required = false) @Nullable String candidateVersion) {
        if (sessionRouter == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "SessionRouter unavailable"));
        }
        String prodVersion = gitopsService.getProdHead(agentName).map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");
        String candidate = (candidateVersion != null && !candidateVersion.isBlank()) ? candidateVersion : prodVersion;

        CanaryTrafficManager canary = new CanaryTrafficManager(prodVersion, candidate, weight);
        sessionRouter.setCanary(agentName, canary);
        return ResponseEntity.ok(Map.of(
                "status", "CANARY_CONFIGURED",
                "agentName", agentName,
                "stableVersion", prodVersion,
                "candidateVersion", candidate,
                "canaryWeightPercentage", weight));
    }

    /**
     * Get Canary Traffic Routing status for an agent.
     */
    @GetMapping("/agents/{name}/canary")
    public ResponseEntity<?> getCanaryTraffic(@PathVariable("name") String agentName) {
        if (sessionRouter == null) {
            return ResponseEntity.ok(Map.of("agentName", agentName, "active", false, "canaryWeightPercentage", 0.0));
        }
        Optional<CanaryTrafficManager> canaryOpt = sessionRouter.getCanary(agentName);
        if (canaryOpt.isEmpty()) {
            return ResponseEntity.ok(Map.of(
                    "agentName", agentName,
                    "active", false,
                    "canaryWeightPercentage", 0.0));
        }
        CanaryTrafficManager canary = canaryOpt.get();
        return ResponseEntity.ok(Map.of(
                "agentName", agentName,
                "active", true,
                "stableVersion", canary.getStableVersion(),
                "candidateVersion", canary.getCandidateVersion(),
                "canaryWeightPercentage", canary.getCanaryWeightPercentage(),
                "circuitTripped", canary.isCircuitTripped()));
    }

    /**
     * Remove Canary Traffic Routing for an agent.
     */
    @DeleteMapping("/agents/{name}/canary")
    public ResponseEntity<Void> removeCanaryTraffic(@PathVariable("name") String agentName) {
        if (sessionRouter != null) {
            sessionRouter.removeCanary(agentName);
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Rollback Production Head to a specified historical version.
     */
    @PostMapping("/agents/{name}/rollback")
    public ResponseEntity<?> rollbackAgent(
            @PathVariable("name") String agentName,
            @RequestParam("targetVersion") String targetVersion) {
        try {
            var existingSpec = agentRepo.getSpec("default-tenant", agentName, targetVersion);
            List<AgentSpec> knownVersions = agentRepo.listVersions("default-tenant", agentName);
            if (!knownVersions.isEmpty()) {
                boolean existsInRepo = knownVersions.stream().anyMatch(s -> targetVersion.equals(s.metadata().version()));
                if (!existsInRepo) {
                    boolean foundInDev = gitopsService.listDevBranches(agentName).stream()
                            .anyMatch(b -> gitopsService.getDevBranch(agentName, b)
                                    .map(s -> targetVersion.equals(s.metadata().version()))
                                    .orElse(false));
                    if (!foundInDev) {
                        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                                "error", "VERSION_NOT_FOUND",
                                "message", "Target version '" + targetVersion + "' does not exist for agent '" + agentName + "'"));
                    }
                }
            }

            GitOpsSyncService.ProdHead rolledBackHead = gitopsService.rollbackProd(agentName, targetVersion);
            if (sessionRouter != null) {
                sessionRouter.removeCanary(agentName);
            }
            var release = gitPromotionAuditService.recordPromotion(
                    agentName, targetVersion, "rollback", "main", rolledBackHead.commitSha());

            if (notificationService != null && existingSpec.isPresent()) {
                NotificationEvent evt = new NotificationEvent(
                        "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                        "default-tenant",
                        "AGENT_ROLLBACK",
                        agentName,
                        "main",
                        targetVersion,
                        "⚠️ Production Rollback: " + agentName + " (v" + targetVersion + ")",
                        "Production head rolled back to version '" + targetVersion + "' (SHA: " + rolledBackHead.commitSha() + ")",
                        "operator",
                        null,
                        null,
                        Map.of("commitSha", rolledBackHead.commitSha()),
                        Instant.now()
                );
                notificationService.notifyEvent("default-tenant", existingSpec.get(), evt);
            }

            return ResponseEntity.ok(Map.of(
                    "status", "ROLLED_BACK",
                    "agentName", agentName,
                    "version", rolledBackHead.currentVersion(),
                    "commitSha", rolledBackHead.commitSha(),
                    "releaseTag", release.releaseTag(),
                    "deployedAt", rolledBackHead.deployedAt().toString()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "ROLLBACK_FAILED",
                    "message", e.getMessage() != null ? e.getMessage() : "Rollback failed"));
        }
    }

    public record GitHubWebhookPayload(
            String ref,
            String after,
            @Nullable String yamlContent) {
    }

    /**
     * GitOps Webhook Endpoint: Ingests GitHub/Git push events.
     */
    @PostMapping("/git/webhook")
    public ResponseEntity<?> handleGitWebhook(
            @RequestParam("agentName") String agentName,
            @RequestBody GitHubWebhookPayload payload) {
        String ref = payload.ref();
        String commitSha = payload.after();
        String branch = ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;

        if ("main".equalsIgnoreCase(branch) || "master".equalsIgnoreCase(branch)) {
            gitopsService.setProdHead(agentName, "git-" + commitSha.substring(0, Math.min(7, commitSha.length())),
                    commitSha);
            return ResponseEntity.ok(Map.of(
                    "status", "PROD_HEAD_SYNCED",
                    "branch", branch,
                    "commitSha", commitSha));
        } else {
            if (payload.yamlContent() != null) {
                try {
                    AgentSpec spec = SpecParser.parseYaml(payload.yamlContent());
                    gitopsService.deployToDev(branch, spec);
                    return ResponseEntity.ok(Map.of(
                            "status", "DEV_BRANCH_SYNCED",
                            "branch", branch,
                            "commitSha", commitSha,
                            "version", spec.metadata().version()));
                } catch (Exception e) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", e.getMessage() != null ? e.getMessage() : "Invalid spec"));
                }
            }
            return ResponseEntity.ok(Map.of("status", "BRANCH_UPDATED", "branch", branch, "commitSha", commitSha));
        }
    }

    public record MultiTenantWebhookRequest(
            @Nullable String ref,
            @Nullable String branch,
            @Nullable String commitSha,
            @Nullable String after,
            @Nullable Map<String, String> files,
            @Nullable String yamlContent,
            @Nullable String rawPayload) {
    }

    /**
     * Registers a tenant Git repository configuration.
     */
    @PostMapping("/gitops/repos")
    public ResponseEntity<TenantGitRepoConfig> registerTenantRepo(@RequestBody TenantGitRepoConfig config) {
        gitRepoRegistry.registerRepo(config);
        return ResponseEntity.status(HttpStatus.CREATED).body(config);
    }

    /**
     * Lists tenant Git repositories, optionally filtered by tenantId.
     */
    @GetMapping("/gitops/repos")
    public ResponseEntity<List<TenantGitRepoConfig>> listTenantRepos(
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId) {
        if (tenantId != null && !tenantId.isBlank()) {
            return ResponseEntity.ok(gitRepoRegistry.listReposForTenant(tenantId));
        }
        return ResponseEntity.ok(gitRepoRegistry.listAllRepos());
    }

    /**
     * Retrieves a specific tenant Git repository configuration.
     */
    @GetMapping("/gitops/repos/{tenantId}/{repoId}")
    public ResponseEntity<TenantGitRepoConfig> getTenantRepo(
            @PathVariable("tenantId") String tenantId,
            @PathVariable("repoId") String repoId) {
        return gitRepoRegistry.getRepo(tenantId, repoId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Deletes a tenant Git repository configuration.
     */
    @DeleteMapping("/gitops/repos/{tenantId}/{repoId}")
    public ResponseEntity<Void> deleteTenantRepo(
            @PathVariable("tenantId") String tenantId,
            @PathVariable("repoId") String repoId) {
        gitRepoRegistry.deleteRepo(tenantId, repoId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Multi-Tenant, Multi-Repository GitOps Webhook Endpoint.
     */
    @PostMapping("/gitops/webhooks/{tenantId}/{repoId}")
    public ResponseEntity<?> handleMultiTenantWebhook(
            @PathVariable("tenantId") String tenantId,
            @PathVariable("repoId") String repoId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) @Nullable String githubSig,
            @RequestHeader(value = "X-Gitlab-Token", required = false) @Nullable String gitlabSig,
            @RequestParam(value = "secret", required = false) @Nullable String querySecret,
            @RequestBody MultiTenantWebhookRequest request) {
        String branch = request.branch();
        if (branch == null && request.ref() != null) {
            branch = request.ref().startsWith("refs/heads/") ? request.ref().substring("refs/heads/".length())
                    : request.ref();
        }
        if (branch == null || branch.isBlank()) {
            branch = "main";
        }

        String commitSha = request.commitSha() != null
                ? request.commitSha()
                : (request.after() != null ? request.after() : UUID.randomUUID().toString().substring(0, 8));

        Map<String, String> files = request.files() != null ? new HashMap<>(request.files()) : new HashMap<>();
        if (files.isEmpty() && request.yamlContent() != null && !request.yamlContent().isBlank()) {
            files.put("agents/agent.yaml", request.yamlContent());
        }

        String sigHeader = githubSig != null ? githubSig : (gitlabSig != null ? gitlabSig : querySecret);
        String payloadToVerify = request.rawPayload() != null
                ? request.rawPayload()
                : (request.yamlContent() != null ? request.yamlContent() : "");

        GitOpsWebhookResult result = multiTenantGitOpsService.processWebhook(
                tenantId,
                repoId,
                branch,
                commitSha,
                files,
                sigHeader != null ? sigHeader : "",
                payloadToVerify);

        if (result.errors().contains("Invalid HMAC-SHA256 signature")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(result);
        }
        if (!result.success() && result.errors().contains("Tenant repository not registered")) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(result);
        }
        if (!result.success()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(result);
        }

        return ResponseEntity.ok(result);
    }

    private AgentDto toAgentDto(AgentSpec spec) {
        String name = spec.metadata().name();
        String version = spec.metadata().version();
        String environment = spec.metadata().environment() != null ? spec.metadata().environment() : "dev";
        String description = spec.metadata().description() != null ? spec.metadata().description() : "";

        String ownerGroup = (spec.rbac() != null && spec.rbac().ownerGroup() != null)
                ? spec.rbac().ownerGroup()
                : "platform-engineering";
        List<String> allowedGroups = spec.rbac() != null ? spec.rbac().allowedGroups() : List.of();
        List<String> allowedUsers = spec.rbac() != null ? spec.rbac().allowedUsers() : List.of();
        boolean requireApproval = spec.rbac() != null && spec.rbac().requireApprovalToDeploy();
        List<String> tags = spec.metadata().tags() != null ? spec.metadata().tags() : List.of();

        Map<String, String> modelClassesMap = new HashMap<>();
        if (spec.modelClasses() != null && !spec.modelClasses().isEmpty()) {
            if (spec.modelClasses().containsKey("FAST_CHEAP")) {
                modelClassesMap.put("fastCheap", spec.modelClasses().get("FAST_CHEAP").modelName());
            } else if (spec.modelClasses().containsKey("fastCheap")) {
                modelClassesMap.put("fastCheap", spec.modelClasses().get("fastCheap").modelName());
            } else {
                modelClassesMap.put("fastCheap", spec.modelClasses().values().iterator().next().modelName());
            }

            if (spec.modelClasses().containsKey("REASONING_HEAVY")) {
                modelClassesMap.put("reasoningHeavy", spec.modelClasses().get("REASONING_HEAVY").modelName());
            } else if (spec.modelClasses().containsKey("reasoningHeavy")) {
                modelClassesMap.put("reasoningHeavy", spec.modelClasses().get("reasoningHeavy").modelName());
            } else {
                modelClassesMap.put("reasoningHeavy", spec.modelClasses().values().iterator().next().modelName());
            }
        } else {
            modelClassesMap.put("fastCheap", "gpt-4o-mini");
            modelClassesMap.put("reasoningHeavy", "gpt-4o");
        }

        List<String> toolNames = new ArrayList<>();
        List<Map<String, Object>> customTools = new ArrayList<>();
        List<Map<String, Object>> mcpServers = new ArrayList<>();

        if (spec.tools() != null) {
            if (spec.tools().local() != null) {
                for (LocalToolDef lt : spec.tools().local()) {
                    toolNames.add(lt.name());
                    Map<String, Object> toolMap = new HashMap<>();
                    toolMap.put("name", lt.name());
                    toolMap.put("type",
                            (lt.inlineCode() != null && !lt.inlineCode().isBlank()) ? "inline" : "entrypoint");
                    toolMap.put("description", lt.description());
                    toolMap.put("entrypoint",
                            lt.entrypoint() != null ? lt.entrypoint() : "worker.tools.custom:" + lt.name());
                    toolMap.put("inlineCode", lt.inlineCode() != null ? lt.inlineCode() : "");
                    toolMap.put("parametersSchema", lt.parametersSchema());
                    toolMap.put("requireApproval", lt.requireApproval());
                    toolMap.put("timeoutSeconds", lt.timeoutSeconds());
                    if (lt.healthCheckEntrypoint() != null) {
                        toolMap.put("healthCheckEntrypoint", lt.healthCheckEntrypoint());
                    }
                    customTools.add(toolMap);
                }
            }
            if (spec.tools().mcp() != null) {
                for (var m : spec.tools().mcp()) {
                    toolNames.add("mcp:" + m.name());
                    Map<String, Object> mcpMap = new HashMap<>();
                    mcpMap.put("id", m.name());
                    mcpMap.put("name", m.name());
                    mcpMap.put("scope", m.scope());
                    mcpMap.put("transport", m.transport());
                    if (m.command() != null)
                        mcpMap.put("command", m.command());
                    if (m.url() != null)
                        mcpMap.put("url", m.url());
                    mcpMap.put("env", m.env());
                    mcpMap.put("requiredScopes", m.requiredScopes());
                    mcpMap.put("requireApproval", m.requireApproval());
                    mcpMap.put("healthCheckPath", m.healthCheckPath());
                    mcpMap.put("status", "healthy");
                    mcpServers.add(mcpMap);
                }
            }
        }

        List<Map<String, Object>> stepsList = new ArrayList<>();
        if (spec.steps() != null) {
            for (var step : spec.steps()) {
                Map<String, Object> stepMap = new HashMap<>();
                stepMap.put("id", step.id());
                stepMap.put("modelClass", step.modelClass());
                stepMap.put("tools", step.tools() != null ? step.tools() : List.of());
                if (step.systemPrompt() != null)
                    stepMap.put("systemPrompt", step.systemPrompt());
                if (step.outputSchema() != null)
                    stepMap.put("outputSchema", step.outputSchema());
                if (step.next() != null)
                    stepMap.put("next", step.next());
                stepMap.put("timeoutSeconds", step.timeoutSeconds());
                stepsList.add(stepMap);
            }
        }

        String yaml;
        try {
            yaml = SpecParser.toYaml(spec);
        } catch (Exception e) {
            yaml = "";
        }

        Optional<GitOpsSyncService.ProdHead> prodHead = gitopsService.getProdHead(name);
        String gitCommitSha = prodHead.map(GitOpsSyncService.ProdHead::commitSha)
                .orElse(gitAgentSyncService.resolveCurrentCommitSha());
        String gitBranch = gitAgentSyncService.resolveCurrentGitBranch();
        String deployedAt = prodHead.map(p -> p.deployedAt().toString()).orElse(Instant.now().toString());

        return new AgentDto(
                name,
                name,
                version,
                environment,
                description,
                spec.instructions(),
                spec.inputSchema(),
                ownerGroup,
                allowedGroups,
                allowedUsers,
                requireApproval,
                tags,
                modelClassesMap,
                spec.modelClasses() != null ? spec.modelClasses() : Map.of(),
                toolNames,
                mcpServers,
                customTools,
                stepsList,
                yaml,
                gitCommitSha,
                gitBranch,
                deployedAt);
    }

    /**
     * Query agent version snapshots with Row-Level RBAC.
     */
    @PostMapping("/analytics/snapshots")
    public ResponseEntity<List<AgentSnapshotRecord>> queryAgentSnapshots(
            @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenantId,
            @RequestParam(value = "agent", required = false) @Nullable String agentName,
            @RequestBody HierarchicalRbacEvaluator.UserPrincipal caller) {
        if (clickHouseConsumer == null) {
            return ResponseEntity.ok(List.of());
        }
        return ResponseEntity.ok(clickHouseConsumer.querySnapshotsWithRbac(tenantId, caller, agentName));
    }

}

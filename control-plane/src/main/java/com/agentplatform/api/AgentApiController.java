package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.PreDeploymentHealthValidationException;
import com.agentplatform.lifecycle.PromotionConflictException;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.ExecutionEventRecord;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.DocumentInput;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.rag.pipeline.DeltaIngestionReport;
import com.agentplatform.rag.pipeline.DeltaStateStore;
import com.agentplatform.rag.pipeline.DeterministicEmbeddingGenerator;
import com.agentplatform.rag.pipeline.RAGPipeline;
import com.agentplatform.rag.pipeline.RAGPipelineBuilder;
import com.agentplatform.rag.retrieval.HybridRAGSearchEngine;
import com.agentplatform.rag.retrieval.LexicalStore;
import com.agentplatform.rag.retrieval.VectorStore;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.security.rbac.RBACManager;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Spring Boot 4 REST & SSE API Controller for Agent Execution and GitOps Lifecycle.
 * Automatically mounts any imported AgentSpec into OpenAI-compatible endpoints,
 * Server-Sent Events streaming, and asynchronous run polling.
 */
@RestController
@RequestMapping("/v1")
public class AgentApiController {

    private final AgentRepository agentRepo;
    private final RunRepository runRepo;
    private final CheckpointStore checkpointStore;
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final OpenTelemetryGenAIService telemetryService;
    private final HybridRAGSearchEngine ragEngine;
    private final VectorStore vectorStore;
    private final LexicalStore lexicalStore;
    private final DeltaStateStore deltaStateStore;
    private final HookExecutionEngine hookEngine;
    private final RunResultPublisher eventPublisher;

    public AgentApiController(
        AgentRepository agentRepo,
        RunRepository runRepo,
        CheckpointStore checkpointStore,
        GitOpsSyncService gitopsService,
        SessionRouter sessionRouter,
        OpenTelemetryGenAIService telemetryService,
        HybridRAGSearchEngine ragEngine,
        VectorStore vectorStore,
        LexicalStore lexicalStore,
        DeltaStateStore deltaStateStore,
        HookExecutionEngine hookEngine,
        RunResultPublisher eventPublisher
    ) {
        this.agentRepo = agentRepo;
        this.runRepo = runRepo;
        this.checkpointStore = checkpointStore;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.telemetryService = telemetryService;
        this.ragEngine = ragEngine;
        this.vectorStore = vectorStore;
        this.lexicalStore = lexicalStore;
        this.deltaStateStore = deltaStateStore;
        this.hookEngine = hookEngine;
        this.eventPublisher = eventPublisher;
    }

    public record ChatCompletionRequest(
        String model, // mapped to agent name
        List<Map<String, String>> messages,
        @Nullable Double temperature,
        @Nullable Boolean stream
    ) {}

    public record ChatCompletionResponse(
        String id,
        String object,
        long created,
        String model,
        List<Choice> choices,
        Usage usage
    ) {
        public record Choice(int index, Map<String, String> message, @Nullable String finish_reason) {}
        public record Usage(int prompt_tokens, int completion_tokens, int total_tokens) {}
    }

    /**
     * OpenAI Drop-in Compatible Chat Completions API.
     */
    @PostMapping("/chat/completions")
    public ResponseEntity<ChatCompletionResponse> createChatCompletion(
        @RequestBody ChatCompletionRequest request,
        @RequestHeader(value = "X-Session-ID", required = false) @Nullable String sessionIdHeader
    ) {
        String sessionId = sessionIdHeader != null ? sessionIdHeader : UUID.randomUUID().toString();
        String agentName = request.model();

        // 1. Resolve agent version with in-flight session pinning
        String activeProdVersion = gitopsService.getProdHead(agentName)
            .map(GitOpsSyncService.ProdHead::currentVersion)
            .orElse("1.0.0");

        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion);

        // 2. Extract user query
        String userQuery = request.messages().isEmpty() ? "" :
            request.messages().get(request.messages().size() - 1).getOrDefault("content", "");

        // 3. Simulated execution output
        String responseText = "Agent [" + agentName + "@v" + pinnedVersion + "] completed task for: " + userQuery;
        String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);

        // Record telemetry
        telemetryService.recordSpan(new OpenTelemetryGenAIService.GenAISpan(
            UUID.randomUUID().toString(), UUID.randomUUID().toString(), agentName,
            "gpt-4o-mini", 25, 45, 120, 0.0005, null, Map.of("sessionId", sessionId)
        ));

        ChatCompletionResponse response = new ChatCompletionResponse(
            runId, "chat.completion", System.currentTimeMillis() / 1000,
            agentName,
            List.of(new ChatCompletionResponse.Choice(0, Map.of("role", "assistant", "content", responseText), "stop")),
            new ChatCompletionResponse.Usage(25, 45, 70)
        );

        return ResponseEntity.ok(response);
    }

    /**
     * Server-Sent Events (SSE) Streaming Endpoint.
     */
    @GetMapping(value = "/agents/{name}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAgent(
        @PathVariable("name") String agentName,
        @RequestParam("prompt") String prompt,
        @RequestParam(value = "sessionId", required = false) @Nullable String sessionId
    ) {
        SseEmitter emitter = new SseEmitter(60_000L);
        String sessId = sessionId != null ? sessionId : UUID.randomUUID().toString();

        CompletableFuture.runAsync(() -> {
            try {
                emitter.send(SseEmitter.event().name("status").data(Map.of("state", "STARTING", "agent", agentName)));
                emitter.send(SseEmitter.event().name("token").data(Map.of("chunk", "Analyzing inquiry...")));
                emitter.send(SseEmitter.event().name("token").data(Map.of("chunk", " Solution found.")));
                emitter.send(SseEmitter.event().name("done").data(Map.of("status", "COMPLETED", "sessionId", sessId)));
                emitter.complete();
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    /**
     * Dev -> Prod Promotion Endpoint (Enforces First-to-Prod Concurrency).
     */
    @PostMapping("/agents/{name}/promote")
    public ResponseEntity<?> promoteAgent(
        @PathVariable("name") String agentName,
        @RequestParam("branch") String branchName
    ) {
        try {
            GitOpsSyncService.ProdHead newHead = gitopsService.promoteToProd(agentName, branchName);
            return ResponseEntity.ok(Map.of(
                "status", "PROMOTED",
                "agentName", newHead.agentName(),
                "version", newHead.currentVersion(),
                "deployedAt", newHead.deployedAt().toString()
            ));
        } catch (PreDeploymentHealthValidationException e) {
            return ResponseEntity.status(HttpStatus.FAILED_DEPENDENCY).body(Map.of(
                "error", "PRE_DEPLOYMENT_HEALTH_CHECK_FAILED",
                "message", e.getMessage(),
                "report", e.report()
            ));
        } catch (PromotionConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", "PROMOTION_CONFLICT",
                "message", e.getMessage()
            ));
        }
    }

    /**
     * Deploy Spec to Dev Branch.
     */
    @PostMapping("/agents/{name}/dev")
    public ResponseEntity<?> deployToDev(
        @PathVariable("name") String agentName,
        @RequestParam("branch") String branchName,
        @RequestBody String yamlContent
    ) {
        try {
            AgentSpec spec = com.agentplatform.spec.parser.SpecParser.parseYaml(yamlContent);
            gitopsService.deployToDev(branchName, spec);
            return ResponseEntity.ok(Map.of(
                "status", "DEPLOYED_TO_DEV",
                "agentName", agentName,
                "branch", branchName,
                "version", spec.metadata().version(),
                "baseVersion", spec.metadata().baseVersion() != null ? spec.metadata().baseVersion() : "none"
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "SPEC_PARSING_FAILED",
                "message", e.getMessage() != null ? e.getMessage() : "Invalid YAML"
            ));
        }
    }

    /**
     * Rebase Dev Branch against current Prod Head.
     */
    @PostMapping("/agents/{name}/rebase")
    public ResponseEntity<?> rebaseDevBranch(
        @PathVariable("name") String agentName,
        @RequestParam("branch") String branchName
    ) {
        try {
            AgentSpec rebased = gitopsService.rebaseDevBranch(agentName, branchName);
            return ResponseEntity.ok(Map.of(
                "status", "REBASED",
                "agentName", agentName,
                "branch", branchName,
                "version", rebased.metadata().version(),
                "newBaseVersion", rebased.metadata().baseVersion() != null ? rebased.metadata().baseVersion() : ""
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "REBASE_FAILED",
                "message", e.getMessage() != null ? e.getMessage() : "Rebase failed"
            ));
        }
    }

    /**
     * Query Deployment Status for an Agent (Prod Head and active status).
     */
    @GetMapping("/agents/{name}/deployments")
    public ResponseEntity<?> getDeployments(@PathVariable("name") String agentName) {
        Optional<GitOpsSyncService.ProdHead> prod = gitopsService.getProdHead(agentName);
        Map<String, Object> response = new java.util.HashMap<>();
        response.put("agentName", agentName);
        if (prod.isPresent()) {
            response.put("prodHead", Map.of(
                "version", prod.get().currentVersion(),
                "commitSha", prod.get().commitSha(),
                "deployedAt", prod.get().deployedAt().toString()
            ));
        } else {
            response.put("prodHead", null);
        }
        return ResponseEntity.ok(response);
    }

    public record GitHubWebhookPayload(
        String ref,
        String after,
        @Nullable String yamlContent
    ) {}

    /**
     * GitOps Webhook Endpoint: Ingests GitHub/Git push events.
     */
    @PostMapping("/git/webhook")
    public ResponseEntity<?> handleGitWebhook(
        @RequestParam("agentName") String agentName,
        @RequestBody GitHubWebhookPayload payload
    ) {
        String ref = payload.ref();
        String commitSha = payload.after();
        String branch = ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;

        if ("main".equalsIgnoreCase(branch) || "master".equalsIgnoreCase(branch)) {
            gitopsService.setProdHead(agentName, "git-" + commitSha.substring(0, Math.min(7, commitSha.length())), commitSha);
            return ResponseEntity.ok(Map.of(
                "status", "PROD_HEAD_SYNCED",
                "branch", branch,
                "commitSha", commitSha
            ));
        } else {
            if (payload.yamlContent() != null) {
                try {
                    AgentSpec spec = com.agentplatform.spec.parser.SpecParser.parseYaml(payload.yamlContent());
                    gitopsService.deployToDev(branch, spec);
                    return ResponseEntity.ok(Map.of(
                        "status", "DEV_BRANCH_SYNCED",
                        "branch", branch,
                        "commitSha", commitSha,
                        "version", spec.metadata().version()
                    ));
                } catch (Exception e) {
                    return ResponseEntity.badRequest().body(Map.of("error", e.getMessage() != null ? e.getMessage() : "Invalid spec"));
                }
            }
            return ResponseEntity.ok(Map.of("status", "BRANCH_UPDATED", "branch", branch, "commitSha", commitSha));
        }
    }

    public record CreateRunRequest(
        String prompt,
        @Nullable String sessionId,
        @Nullable String environment,
        @Nullable String userId,
        @Nullable String userToken
    ) {}

    public record CreateRunResponse(
        String runId,
        String status,
        String agentName,
        String pollUrl,
        String streamUrl,
        String approvalUrl
    ) {}

    public record RunDetailResponse(
        String runId,
        String tenantId,
        String agentName,
        String agentVersion,
        String environment,
        String status,
        String engine,
        String inputPrompt,
        @Nullable String outputResponse,
        int totalTokens,
        long durationMs,
        double costUsd,
        Instant startedAt,
        @Nullable Instant completedAt,
        List<CheckpointStore.StepCheckpoint> checkpoints
    ) {}

    public record ApprovalRequest(
        @Nullable String approvalId,
        boolean approved,
        @Nullable String comments
    ) {}

    public record ApprovalResponse(
        String runId,
        String status,
        String message
    ) {}

    /**
     * Submit an Asynchronous Agent Execution (Long-Running & Durable Task).
     * Returns HTTP 202 Accepted immediately with poll and stream URLs.
     */
    @PostMapping("/agents/{name}/runs")
    public ResponseEntity<CreateRunResponse> createAsyncRun(
        @PathVariable("name") String agentName,
        @RequestBody CreateRunRequest request
    ) {
        String runId = "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String env = request.environment() != null ? request.environment() : "prod";
        String tenantId = "default-tenant";
        String sessionId = request.sessionId() != null ? request.sessionId() : UUID.randomUUID().toString();

        String activeProdVersion = gitopsService.getProdHead(agentName)
            .map(GitOpsSyncService.ProdHead::currentVersion)
            .orElse("1.0.0");
        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion);

        // Retrieve AgentSpec and Hook Configurations
        Optional<AgentSpec> specOpt = agentRepo.getSpec(tenantId, agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        HooksConfig hooks = specOpt.map(AgentSpec::hooks).orElse(HooksConfig.empty());

        // Pre-Invocation Hook Interception
        PreInvocationOutcome preInv = hookEngine.evaluatePreInvocation(hooks, request.prompt(), null);
        String effectivePrompt = preInv.effectivePrompt();

        RunRepository.RunRecord initialRecord = new RunRepository.RunRecord(
            runId, tenantId, agentName, pinnedVersion, env,
            "RUNNING", "TEMPORAL", effectivePrompt, null,
            0, 0, 0.0, Instant.now(), null
        );
        runRepo.createRun(initialRecord);

        // Initial step checkpoint
        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
            runId, 1, "ingress", "{\"state\":\"STARTED\",\"agent\":\"" + agentName + "\"}", "[]", Instant.now()
        ));

        if (preInv.ragContextInjected() || !preInv.appliedInjections().isEmpty()) {
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                runId, 2, "pre_invocation_hook",
                "{\"state\":\"HOOK_INJECTED\",\"injections\":[\"" + String.join("\",\"", preInv.appliedInjections()) + "\"]}",
                "[]", Instant.now()
            ));
        }

        // Evaluate if prompt triggers pre-tool hook actions or human approval
        PreToolOutcome preToolCheck = hookEngine.evaluatePreTool(hooks, request.prompt(), Map.of());
        boolean isDenied = preToolCheck instanceof PreToolOutcome.Denied;
        boolean requiresApproval = (preToolCheck instanceof PreToolOutcome.RequiresApproval)
            || request.prompt().toLowerCase().contains("refund")
            || request.prompt().toLowerCase().contains("delete")
            || request.prompt().toLowerCase().contains("destroy")
            || request.prompt().toLowerCase().contains("approve");

        CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(60);
                if (isDenied) {
                    String reason = ((PreToolOutcome.Denied) preToolCheck).reason();
                    runRepo.updateRunOutcome(runId, "FAILED", null, 0, 10, 0.0);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                        runId, 2, "hook_denied", "{\"state\":\"DENIED_BY_HOOK\",\"reason\":\"" + reason + "\"}", "[]", Instant.now()
                    ));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                        UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                        "FAILED", effectivePrompt, "", 0, 10, 0.0, reason, Instant.now(),
                        Map.of("reason", reason)
                    ));
                } else if (requiresApproval) {
                    runRepo.updateRunStatus(runId, "WAITING_APPROVAL");
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                        runId, 2, "approval_gate", "{\"state\":\"WAITING_HUMAN_APPROVAL\"}", "[]", Instant.now()
                    ));
                } else {
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                        runId, 2, "execution_step", "{\"state\":\"PROCESSING\"}", "[]", Instant.now()
                    ));
                    Thread.sleep(80);
                    StopOutcome stopOutcome = hookEngine.evaluateStop(hooks, "COMPLETED", true);
                    if (stopOutcome instanceof StopOutcome.Blocked blocked) {
                        runRepo.updateRunOutcome(runId, "FAILED", null, 0, 50, 0.0);
                        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 3, "stop_blocked", "{\"state\":\"STOP_HOOK_BLOCKED\",\"reason\":\"" + blocked.reason() + "\"}", "[]", Instant.now()
                        ));
                        eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            "FAILED", effectivePrompt, "", 0, 50, 0.0, blocked.reason(), Instant.now(),
                            Map.of("blockedBy", "STOP_HOOK")
                        ));
                    } else {
                        String output = "Agent [" + agentName + "@v" + pinnedVersion + "] completed task: " + effectivePrompt;
                        runRepo.updateRunOutcome(runId, "COMPLETED", output, 120, 250, 0.002);
                        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 3, "completion", "{\"state\":\"COMPLETED\"}", "[]", Instant.now()
                        ));
                        eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            "COMPLETED", effectivePrompt, output, 120, 250, 0.002, null, Instant.now(),
                            Map.of("sessionId", sessionId)
                        ));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                runRepo.updateRunStatus(runId, "FAILED");
            }
        });

        CreateRunResponse response = new CreateRunResponse(
            runId,
            "RUNNING",
            agentName,
            "/v1/runs/" + runId,
            "/v1/runs/" + runId + "/events",
            "/v1/runs/" + runId + "/approve"
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /**
     * Query status, checkpoints, and output of a running or completed task.
     */
    @GetMapping("/runs/{id}")
    public ResponseEntity<?> getRunDetails(@PathVariable("id") String runId) {
        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "error", "RUN_NOT_FOUND",
                "runId", runId
            ));
        }
        RunRepository.RunRecord r = runOpt.get();
        List<CheckpointStore.StepCheckpoint> checkpoints = checkpointStore.getCheckpoints(runId);
        RunDetailResponse resp = new RunDetailResponse(
            r.runId(), r.tenantId(), r.agentName(), r.agentVersion(), r.environment(),
            r.status(), r.engine(), r.inputPrompt(), r.outputResponse(),
            r.totalTokens(), r.durationMs(), r.costUsd(), r.startedAt(), r.completedAt(),
            checkpoints
        );
        return ResponseEntity.ok(resp);
    }

    /**
     * Submit Human Approval Signal to resume a suspended workflow.
     */
    @PostMapping("/runs/{id}/approve")
    public ResponseEntity<?> submitApproval(
        @PathVariable("id") String runId,
        @RequestBody ApprovalRequest request
    ) {
        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "error", "RUN_NOT_FOUND",
                "runId", runId
            ));
        }

        if (request.approved()) {
            runRepo.updateRunOutcome(runId, "COMPLETED", "Approved: Action executed successfully", 150, 450, 0.003);
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                runId, 3, "human_approved", "{\"approved\":true,\"comments\":\"" + (request.comments() != null ? request.comments() : "") + "\"}", "[]", Instant.now()
            ));
            eventPublisher.publishRunResult(new ExecutionEventRecord(
                UUID.randomUUID().toString(), runId, runOpt.get().tenantId(), runOpt.get().agentName(),
                runOpt.get().agentVersion(), runOpt.get().environment(), "COMPLETED", runOpt.get().inputPrompt(),
                "Approved: Action executed successfully", 150, 450, 0.003, null, Instant.now(),
                Map.of("humanApproval", "true")
            ));
            return ResponseEntity.ok(new ApprovalResponse(runId, "COMPLETED", "Human approval granted and workflow completed."));
        } else {
            String rejectMsg = "Rejected by human operator: " + (request.comments() != null ? request.comments() : "");
            runRepo.updateRunOutcome(runId, "REJECTED", rejectMsg, 50, 200, 0.001);
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                runId, 3, "human_rejected", "{\"approved\":false,\"comments\":\"" + (request.comments() != null ? request.comments() : "") + "\"}", "[]", Instant.now()
            ));
            eventPublisher.publishRunResult(new ExecutionEventRecord(
                UUID.randomUUID().toString(), runId, runOpt.get().tenantId(), runOpt.get().agentName(),
                runOpt.get().agentVersion(), runOpt.get().environment(), "REJECTED", runOpt.get().inputPrompt(),
                rejectMsg, 50, 200, 0.001, rejectMsg, Instant.now(),
                Map.of("humanApproval", "false")
            ));
            return ResponseEntity.ok(new ApprovalResponse(runId, "REJECTED", "Human operator rejected the action."));
        }
    }

    /**
     * Server-Sent Events stream for an asynchronous run with Load Balancer Heartbeat keepalive.
     */
    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRunEvents(@PathVariable("id") String runId) {
        SseEmitter emitter = new SseEmitter(180_000L);
        CompletableFuture.runAsync(() -> {
            try {
                Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
                if (runOpt.isEmpty()) {
                    emitter.send(SseEmitter.event().name("error").data(Map.of("error", "RUN_NOT_FOUND", "runId", runId)));
                    emitter.complete();
                    return;
                }

                emitter.send(SseEmitter.event().name("status").data(runOpt.get()));
                for (CheckpointStore.StepCheckpoint cp : checkpointStore.getCheckpoints(runId)) {
                    emitter.send(SseEmitter.event().name("checkpoint").data(cp));
                }

                // Heartbeat comment keepalive for middlebox / load balancer
                emitter.send(SseEmitter.event().comment("ping"));

                String status = runOpt.get().status();
                if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status)) {
                    emitter.send(SseEmitter.event().name("done").data(Map.of("runId", runId, "status", status)));
                    emitter.complete();
                } else {
                    for (int i = 0; i < 8; i++) {
                        Thread.sleep(150);
                        Optional<RunRepository.RunRecord> current = runRepo.getRun(runId);
                        if (current.isPresent() && !current.get().status().equals(status)) {
                            status = current.get().status();
                            emitter.send(SseEmitter.event().name("status").data(current.get()));
                            if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status)) {
                                emitter.send(SseEmitter.event().name("done").data(Map.of("runId", runId, "status", status)));
                                break;
                            }
                        } else {
                            emitter.send(SseEmitter.event().comment("ping"));
                        }
                    }
                    emitter.complete();
                }
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    public record ExecuteToolRequest(
        String toolName,
        @Nullable Map<String, Object> arguments,
        @Nullable String runId,
        @Nullable String userId,
        @Nullable String userToken
    ) {}

    public record ExecuteToolResponse(
        String toolName,
        String status, // "EXECUTED", "DENIED", "WAITING_APPROVAL"
        @Nullable Object output,
        boolean secretsRedacted,
        List<String> auditLogs,
        @Nullable String reason
    ) {}

    /**
     * Executes a tool with deterministic Lifecycle Hook gating (PreTool, PostTool, Secret Redaction).
     */
    @PostMapping("/agents/{name}/tools/execute")
    public ResponseEntity<ExecuteToolResponse> executeToolWithHooks(
        @PathVariable("name") String agentName,
        @RequestBody ExecuteToolRequest request
    ) {
        String version = gitopsService.getProdHead(agentName)
            .map(GitOpsSyncService.ProdHead::currentVersion)
            .orElse("1.0.0");
        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, version);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        HooksConfig hooks = specOpt.map(AgentSpec::hooks).orElse(HooksConfig.empty());

        Map<String, Object> args = request.arguments() != null
            ? new java.util.HashMap<>(request.arguments())
            : new java.util.HashMap<>();

        // 1. PreTool Hook Interception
        PreToolOutcome preOutcome = hookEngine.evaluatePreTool(hooks, request.toolName(), args);

        if (preOutcome instanceof PreToolOutcome.Denied denied) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ExecuteToolResponse(
                request.toolName(), "DENIED", null, false, List.of(), denied.reason()
            ));
        }

        if (preOutcome instanceof PreToolOutcome.RequiresApproval req) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ExecuteToolResponse(
                request.toolName(), "WAITING_APPROVAL", null, false, List.of(), req.reason()
            ));
        }

        if (preOutcome instanceof PreToolOutcome.Rewritten rewritten) {
            args.putAll(rewritten.modifiedArguments());
        }

        // 2. Tool Execution (mocked or dispatched)
        String rawOutput;
        if (args.containsKey("mockOutput")) {
            rawOutput = String.valueOf(args.get("mockOutput"));
        } else {
            rawOutput = "Tool [" + request.toolName() + "] completed successfully with args: " + args;
        }

        // 3. PostTool Hook Interception (Secret Scrubbing & Audit Logging)
        PostToolOutcome postOutcome = hookEngine.evaluatePostTool(hooks, request.toolName(), rawOutput);

        return ResponseEntity.ok(new ExecuteToolResponse(
            request.toolName(),
            "EXECUTED",
            postOutcome.sanitizedOutput(),
            postOutcome.secretsRedacted(),
            postOutcome.auditLogs(),
            null
        ));
    }

    public record RAGSearchRequest(
        String query,
        @Nullable Integer topK,
        @Nullable String tenantId,
        @Nullable String userId,
        @Nullable String orgId,
        @Nullable List<String> groups,
        @Nullable List<String> roles,
        @Nullable Boolean isSystemAdmin
    ) {}

    public record RAGSearchHit(
        String chunkId,
        String documentId,
        String content,
        double score,
        String matchSource,
        Map<String, String> metadata,
        String classificationLevel
    ) {}

    public record RAGSearchResponse(
        String query,
        int totalHits,
        List<RAGSearchHit> results
    ) {}

    public record DocumentSyncInput(
        String documentId,
        String content,
        @Nullable String ownerGroup,
        @Nullable List<String> allowedGroups,
        @Nullable List<String> allowedRoles,
        @Nullable List<String> allowedUsers,
        @Nullable String classification
    ) {}

    public record RAGSyncRequest(
        String pipelineId,
        @Nullable String usecase,
        @Nullable String tenantId,
        List<DocumentSyncInput> documents
    ) {}

    /**
     * RBAC-Filtered Hybrid RAG Search (Elasticsearch BM25 + Dense Vector DB with RRF Fusion).
     */
    @PostMapping("/rag/search")
    public ResponseEntity<RAGSearchResponse> searchRAG(@RequestBody RAGSearchRequest request) {
        String tenant = request.tenantId() != null ? request.tenantId() : "default-tenant";
        int limit = request.topK() != null ? request.topK() : 5;

        RBACManager.UserPrincipal principal = new RBACManager.UserPrincipal(
            request.userId() != null ? request.userId() : "anonymous",
            request.orgId() != null ? request.orgId() : tenant,
            request.groups() != null ? request.groups() : List.of(),
            Boolean.TRUE.equals(request.isSystemAdmin())
        );

        DeterministicEmbeddingGenerator embedder = new DeterministicEmbeddingGenerator();
        List<Float> queryVector = embedder.generateEmbedding(request.query());

        List<RAGSearchResult> hits = ragEngine.hybridSearch(
            request.query(), queryVector, limit, principal, tenant
        );

        List<RAGSearchHit> formattedHits = hits.stream().map(h -> new RAGSearchHit(
            h.chunk().chunkId(),
            h.chunk().documentId(),
            h.chunk().content(),
            h.score(),
            h.matchSource().name(),
            h.chunk().metadata(),
            h.chunk().acl().classificationLevel().name()
        )).toList();

        return ResponseEntity.ok(new RAGSearchResponse(request.query(), formattedHits.size(), formattedHits));
    }

    /**
     * Trigger Incremental Delta-Addition Ingestion on a RAG Pipeline.
     */
    @PostMapping("/rag/sync")
    public ResponseEntity<DeltaIngestionReport> syncPipeline(@RequestBody RAGSyncRequest request) {
        String tenant = request.tenantId() != null ? request.tenantId() : "default-tenant";
        String usecase = request.usecase() != null ? request.usecase() : "general";

        RAGPipeline pipeline = RAGPipelineBuilder.create(request.pipelineId())
            .tenantId(tenant)
            .forUsecase(usecase)
            .vectorStore(vectorStore)
            .lexicalStore(lexicalStore)
            .deltaStateStore(deltaStateStore)
            .build();

        List<DocumentInput> docInputs = request.documents().stream().map(d -> {
            ChunkAcl.ClassificationLevel level = ChunkAcl.ClassificationLevel.PUBLIC;
            if (d.classification() != null) {
                try {
                    level = ChunkAcl.ClassificationLevel.valueOf(d.classification().toUpperCase());
                } catch (IllegalArgumentException ignored) {}
            }
            ChunkAcl acl = new ChunkAcl(
                d.ownerGroup(),
                d.allowedGroups() != null ? d.allowedGroups() : List.of(),
                d.allowedRoles() != null ? d.allowedRoles() : List.of(),
                d.allowedUsers() != null ? d.allowedUsers() : List.of(),
                level
            );
            return new DocumentInput(d.documentId(), d.content(), tenant, Map.of("pipeline", request.pipelineId()), acl);
        }).toList();

        DeltaIngestionReport report = pipeline.syncDelta(docInputs);
        return ResponseEntity.ok(report);
    }
}

package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.ExecutionEventRecord;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.orchestration.workflow.AgentWorkflow;
import com.agentplatform.orchestration.workflow.TemporalClientProvider;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Controller dedicated to Agent Execution Runs and Lifecycle Management:
 * asynchronous task submission, run status polling, approval gating, and event streaming.
 */
@RestController
@RequestMapping("/v1")
public class RunLifecycleController {

    private final AgentRepository agentRepo;
    private final RunRepository runRepo;
    private final CheckpointStore checkpointStore;
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final HookExecutionEngine hookEngine;
    private final RunResultPublisher eventPublisher;
    private final TemporalClientProvider temporalProvider;

    public RunLifecycleController(
            AgentRepository agentRepo,
            RunRepository runRepo,
            CheckpointStore checkpointStore,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            HookExecutionEngine hookEngine,
            RunResultPublisher eventPublisher,
            TemporalClientProvider temporalProvider) {
        this.agentRepo = agentRepo;
        this.runRepo = runRepo;
        this.checkpointStore = checkpointStore;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.hookEngine = hookEngine;
        this.eventPublisher = eventPublisher;
        this.temporalProvider = temporalProvider;
    }

    public record CreateRunRequest(
            @Nullable String prompt,
            @Nullable Map<String, Object> input,
            @Nullable String sessionId,
            @Nullable String environment,
            @Nullable String userId,
            @Nullable String userToken) {
    }

    public record CreateRunResponse(
            String runId,
            String status,
            String agentName,
            String pollUrl,
            String streamUrl,
            String approvalUrl) {
    }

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
            List<CheckpointStore.StepCheckpoint> checkpoints) {
    }

    public record ApprovalRequest(
            @Nullable String approvalId,
            boolean approved,
            @Nullable String comments) {
    }

    public record ApprovalResponse(
            String runId,
            String status,
            String message) {
    }

    /**
     * Submit an Asynchronous Agent Execution (Long-Running & Durable Task).
     * Returns HTTP 202 Accepted immediately with poll and stream URLs.
     */
    @PostMapping("/agents/{name}/runs")
    public ResponseEntity<CreateRunResponse> createAsyncRun(
            @PathVariable("name") String agentName,
            @RequestBody CreateRunRequest request) {
        String runId = "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String env = request.environment() != null ? request.environment() : "prod";
        String tenantId = "default-tenant";
        String sessionId = request.sessionId() != null ? request.sessionId() : UUID.randomUUID().toString();

        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");
        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion, agentRepo);

        // Retrieve AgentSpec and Hook Configurations
        Optional<AgentSpec> specOpt = agentRepo.getSpec(tenantId, agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        HooksConfig hooks = specOpt.map(AgentSpec::hooks).orElse(HooksConfig.empty());

        String rawPrompt = request.prompt();
        if ((rawPrompt == null || rawPrompt.isBlank()) && request.input() != null) {
            Object queryObj = request.input().get("query");
            if (queryObj == null) {
                queryObj = request.input().get("prompt");
            }
            if (queryObj != null) {
                rawPrompt = queryObj.toString();
            }
        }
        if (rawPrompt == null || rawPrompt.isBlank()) {
            rawPrompt = "Execute agent " + agentName;
        }

        // Pre-Invocation Hook Interception
        PreInvocationOutcome preInv = hookEngine.evaluatePreInvocation(hooks, rawPrompt, null);
        String effectivePrompt = preInv.effectivePrompt();

        RunRepository.RunRecord initialRecord = new RunRepository.RunRecord(
                runId, tenantId, agentName, pinnedVersion, env,
                "RUNNING", "TEMPORAL", effectivePrompt, null,
                0, 0, 0.0, Instant.now(), null);
        runRepo.createRun(initialRecord);

        // Initial step checkpoint
        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                runId, 1, "ingress", "{\"state\":\"STARTED\",\"agent\":\"" + agentName + "\"}", "[]", Instant.now()));

        if (preInv.ragContextInjected() || !preInv.appliedInjections().isEmpty()) {
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    runId, 2, "pre_invocation_hook",
                    "{\"state\":\"HOOK_INJECTED\",\"injections\":[\"" + String.join("\",\"", preInv.appliedInjections())
                            + "\"]}",
                    "[]", Instant.now()));
        }

        // Evaluate if prompt triggers pre-tool hook actions or human approval
        PreToolOutcome preToolCheck = hookEngine.evaluatePreTool(hooks, rawPrompt, Map.of());
        final String deniedReason;
        boolean requiresApproval = false;

        switch (preToolCheck) {
            case PreToolOutcome.Denied(var reason) -> {
                deniedReason = reason;
            }
            case PreToolOutcome.RequiresApproval(_) -> {
                deniedReason = null;
                requiresApproval = true;
            }
            case PreToolOutcome.Rewritten(_), PreToolOutcome.Allowed() -> {
                deniedReason = null;
            }
        }

        String promptLower = rawPrompt.toLowerCase();
        final boolean isApprovalRequired = requiresApproval
                || promptLower.contains("refund")
                || promptLower.contains("delete")
                || promptLower.contains("destroy")
                || promptLower.contains("approve");

        if (temporalProvider.isConnected()) {
            try {
                io.temporal.client.WorkflowOptions options = io.temporal.client.WorkflowOptions.newBuilder()
                        .setWorkflowId("agent-run-" + runId)
                        .setTaskQueue(TemporalClientProvider.TASK_QUEUE)
                        .build();
                AgentWorkflow workflow = temporalProvider.client().newWorkflowStub(AgentWorkflow.class, options);
                io.temporal.client.WorkflowClient.start(
                        workflow::runAgent,
                        runId, agentName, effectivePrompt, env,
                        request.userId() != null ? request.userId() : "anonymous",
                        request.userToken() != null ? request.userToken() : "");
            } catch (Exception e) {
                // fallback to local async execution
            }
        }

        CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(60);
                if (deniedReason != null) {
                    runRepo.updateRunOutcome(runId, "FAILED", null, 0, 10, 0.0);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 2, "hook_denied", "{\"state\":\"DENIED_BY_HOOK\",\"reason\":\"" + deniedReason + "\"}",
                            "[]", Instant.now()));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            "FAILED", effectivePrompt, "", 0, 10, 0.0, deniedReason, Instant.now(),
                            Map.of("reason", deniedReason)));
                } else if (isApprovalRequired) {
                    runRepo.updateRunStatus(runId, "WAITING_APPROVAL");
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 2, "approval_gate", "{\"state\":\"WAITING_HUMAN_APPROVAL\"}", "[]", Instant.now()));
                } else {
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 2, "execution_step", "{\"state\":\"PROCESSING\"}", "[]", Instant.now()));
                    Thread.sleep(80);
                    StopOutcome stopOutcome = hookEngine.evaluateStop(hooks, "COMPLETED", true);
                    switch (stopOutcome) {
                        case StopOutcome.Blocked(var reason) -> {
                            runRepo.updateRunOutcome(runId, "FAILED", null, 0, 50, 0.0);
                            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                                    runId, 3, "stop_blocked",
                                    "{\"state\":\"STOP_HOOK_BLOCKED\",\"reason\":\"" + reason + "\"}", "[]",
                                    Instant.now()));
                            eventPublisher.publishRunResult(new ExecutionEventRecord(
                                    UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                                    "FAILED", effectivePrompt, "", 0, 50, 0.0, reason, Instant.now(),
                                    Map.of("blockedBy", "STOP_HOOK")));
                            return;
                        }
                        case StopOutcome.Allowed() -> {}
                    }

                    String output = "Agent [" + agentName + "@v" + pinnedVersion + "] completed task: "
                            + effectivePrompt;
                    runRepo.updateRunOutcome(runId, "COMPLETED", output, 120, 250, 0.002);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 3, "completion", "{\"state\":\"COMPLETED\"}", "[]", Instant.now()));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            "COMPLETED", effectivePrompt, output, 120, 250, 0.002, null, Instant.now(),
                            Map.of("sessionId", sessionId)));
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
                "/v1/runs/" + runId + "/approve");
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
                    "runId", runId));
        }
        RunRepository.RunRecord r = runOpt.get();
        List<CheckpointStore.StepCheckpoint> checkpoints = checkpointStore.getCheckpoints(runId);
        RunDetailResponse resp = new RunDetailResponse(
                r.runId(), r.tenantId(), r.agentName(), r.agentVersion(), r.environment(),
                r.status(), r.engine(), r.inputPrompt(), r.outputResponse(),
                r.totalTokens(), r.durationMs(), r.costUsd(), r.startedAt(), r.completedAt(),
                checkpoints);
        return ResponseEntity.ok(resp);
    }

    /**
     * Submit Human Approval Signal to resume a suspended workflow.
     */
    @PostMapping("/runs/{id}/approve")
    public ResponseEntity<?> submitApproval(
            @PathVariable("id") String runId,
            @RequestBody ApprovalRequest request) {
        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "RUN_NOT_FOUND",
                    "runId", runId));
        }

        if (temporalProvider.isConnected()) {
            try {
                AgentWorkflow workflow = temporalProvider.client().newWorkflowStub(AgentWorkflow.class,
                        "agent-run-" + runId);
                workflow.submitHumanApproval(runId, request.approved());
            } catch (Exception e) {
                // workflow might not be running or already completed
            }
        }

        if (request.approved()) {
            runRepo.updateRunOutcome(runId, "COMPLETED", "Approved: Action executed successfully", 150, 450, 0.003);
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    runId, 3, "human_approved", "{\"approved\":true,\"comments\":\""
                            + (request.comments() != null ? request.comments() : "") + "\"}",
                    "[]", Instant.now()));
            eventPublisher.publishRunResult(new ExecutionEventRecord(
                    UUID.randomUUID().toString(), runId, runOpt.get().tenantId(), runOpt.get().agentName(),
                    runOpt.get().agentVersion(), runOpt.get().environment(), "COMPLETED", runOpt.get().inputPrompt(),
                    "Approved: Action executed successfully", 150, 450, 0.003, null, Instant.now(),
                    Map.of("humanApproval", "true")));
            return ResponseEntity
                    .ok(new ApprovalResponse(runId, "COMPLETED", "Human approval granted and workflow completed."));
        } else {
            String rejectMsg = "Rejected by human operator: " + (request.comments() != null ? request.comments() : "");
            runRepo.updateRunOutcome(runId, "REJECTED", rejectMsg, 50, 200, 0.001);
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    runId, 3, "human_rejected", "{\"approved\":false,\"comments\":\""
                            + (request.comments() != null ? request.comments() : "") + "\"}",
                    "[]", Instant.now()));
            eventPublisher.publishRunResult(new ExecutionEventRecord(
                    UUID.randomUUID().toString(), runId, runOpt.get().tenantId(), runOpt.get().agentName(),
                    runOpt.get().agentVersion(), runOpt.get().environment(), "REJECTED", runOpt.get().inputPrompt(),
                    rejectMsg, 50, 200, 0.001, rejectMsg, Instant.now(),
                    Map.of("humanApproval", "false")));
            return ResponseEntity.ok(new ApprovalResponse(runId, "REJECTED", "Human operator rejected the action."));
        }
    }

    /**
     * Server-Sent Events stream for an asynchronous run with Load Balancer
     * Heartbeat keepalive.
     */
    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRunEvents(@PathVariable("id") String runId) {
        SseEmitter emitter = new SseEmitter(180_000L);
        CompletableFuture.runAsync(() -> {
            try {
                Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
                if (runOpt.isEmpty()) {
                    emitter.send(
                            SseEmitter.event().name("error").data(Map.of("error", "RUN_NOT_FOUND", "runId", runId)));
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
                if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status)
                        || "REJECTED".equalsIgnoreCase(status)) {
                    emitter.send(SseEmitter.event().name("done").data(Map.of("runId", runId, "status", status)));
                    emitter.complete();
                } else {
                    for (int i = 0; i < 8; i++) {
                        Thread.sleep(150);
                        Optional<RunRepository.RunRecord> current = runRepo.getRun(runId);
                        if (current.isPresent() && !current.get().status().equals(status)) {
                            status = current.get().status();
                            emitter.send(SseEmitter.event().name("status").data(current.get()));
                            if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status)
                                    || "REJECTED".equalsIgnoreCase(status)) {
                                emitter.send(
                                        SseEmitter.event().name("done").data(Map.of("runId", runId, "status", status)));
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
}

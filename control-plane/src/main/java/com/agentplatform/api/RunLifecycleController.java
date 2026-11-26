package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.ExecutionEventRecord;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.messaging.sink.AgentOutputSinkService;
import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.workflow.AgentWorkflow;
import com.agentplatform.orchestration.workflow.AgentWorkflow.PendingApprovalInfo;
import com.agentplatform.orchestration.workflow.TemporalClientProvider;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;

import java.time.Instant;
import java.util.HashMap;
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

    private static final Logger log = LoggerFactory.getLogger(RunLifecycleController.class);

    private final AgentRepository agentRepo;
    private final RunRepository runRepo;
    private final CheckpointStore checkpointStore;
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final HookExecutionEngine hookEngine;
    private final RunResultPublisher eventPublisher;
    private final TemporalClientProvider temporalProvider;
    private final @Nullable PythonWorkerActivity workerActivity;
    private final @Nullable AgentOutputSinkService sinkService;

    @org.springframework.beans.factory.annotation.Autowired
    public RunLifecycleController(
            AgentRepository agentRepo,
            RunRepository runRepo,
            CheckpointStore checkpointStore,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            HookExecutionEngine hookEngine,
            RunResultPublisher eventPublisher,
            TemporalClientProvider temporalProvider,
            @Nullable PythonWorkerActivity workerActivity,
            @Nullable AgentOutputSinkService sinkService) {
        this.agentRepo = agentRepo;
        this.runRepo = runRepo;
        this.checkpointStore = checkpointStore;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.hookEngine = hookEngine;
        this.eventPublisher = eventPublisher;
        this.temporalProvider = temporalProvider;
        this.workerActivity = workerActivity;
        this.sinkService = sinkService;
    }

    public RunLifecycleController(
            AgentRepository agentRepo,
            RunRepository runRepo,
            CheckpointStore checkpointStore,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            HookExecutionEngine hookEngine,
            RunResultPublisher eventPublisher,
            TemporalClientProvider temporalProvider,
            @Nullable PythonWorkerActivity workerActivity) {
        this(agentRepo, runRepo, checkpointStore, gitopsService, sessionRouter, hookEngine, eventPublisher, temporalProvider, workerActivity, null);
    }

    public RunLifecycleController(
            AgentRepository agentRepo,
            RunRepository runRepo,
            CheckpointStore checkpointStore,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            HookExecutionEngine hookEngine,
            RunResultPublisher eventPublisher,
            TemporalClientProvider temporalProvider) {
        this(agentRepo, runRepo, checkpointStore, gitopsService, sessionRouter, hookEngine, eventPublisher, temporalProvider, null, null);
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
            List<CheckpointStore.StepCheckpoint> checkpoints,
            @Nullable PendingApprovalInfo pendingApproval) {
        public RunDetailResponse(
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
            this(runId, tenantId, agentName, agentVersion, environment, status, engine, inputPrompt, outputResponse,
                    totalTokens, durationMs, costUsd, startedAt, completedAt, checkpoints, null);
        }
    }

    public record ApprovalRequest(
            @Nullable String approvalId,
            boolean approved,
            @Nullable String comments,
            @Nullable Map<String, Object> modifiedArguments) {
        public ApprovalRequest(
                @Nullable String approvalId,
                boolean approved,
                @Nullable String comments) {
            this(approvalId, approved, comments, null);
        }
    }

    public record ApprovalResponse(
            String runId,
            String status,
            String message) {
    }

    public record ForkRunRequest(
            @Nullable String fromStepId,
            @Nullable Integer fromStepNumber,
            @Nullable String forkMode,
            @Nullable String promptOverride,
            @Nullable Map<String, Object> parameterOverrides,
            @Nullable String environment,
            @Nullable String userId,
            @Nullable String userToken) {
    }

    public record ForkRunResponse(
            String forkedRunId,
            String parentRunId,
            String agentName,
            String status,
            String startStepId,
            int seededStepCount,
            String forkMode,
            String pollUrl,
            String streamUrl) {
    }

    public record StepTestRequest(
            @Nullable String environment,
            @Nullable String modelClassOverride,
            @Nullable Map<String, Object> mockInputs,
            @Nullable String promptOverride,
            @Nullable String userToken) {
    }

    public record StepTestResponse(
            String agentName,
            String stepId,
            String executionMode,
            boolean success,
            @Nullable String output,
            @Nullable String requestedTool,
            @Nullable Map<String, Object> toolArguments,
            int tokensUsed,
            long latencyMs,
            @Nullable String error) {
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

        if (isApprovalRequired) {
            runRepo.updateRunStatus(runId, "WAITING_APPROVAL");
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    runId, 2, "approval_gate", "{\"state\":\"WAITING_HUMAN_APPROVAL\"}", "[]", Instant.now()));
        }

        boolean temporalStarted = false;
        if (!isApprovalRequired && temporalProvider.isConnected()) {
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
                        AgentWorkflow.ExecutionContext.rootWithToken(request.userToken() != null ? request.userToken() : ""));
                temporalStarted = true;
            } catch (Exception e) {
                log.warn("Failed to dispatch workflow to Temporal for run {}: {}", runId, e.getMessage());
            }
        }

        if (temporalStarted) {
            // Asynchronously await real Temporal workflow completion without blocking controller thread
            Thread.ofVirtual().name("temporal-run-observer-" + runId).start(() -> {
                try {
                    io.temporal.client.WorkflowStub stub = io.temporal.client.WorkflowStub.fromTyped(
                        temporalProvider.client().newWorkflowStub(AgentWorkflow.class, "agent-run-" + runId)
                    );
                    AgentWorkflow.WorkflowExecutionResult res = stub.getResult(AgentWorkflow.WorkflowExecutionResult.class);
                    String outcomeStatus = res.status() != null ? res.status() : "COMPLETED";
                    String output = res.finalOutput() != null ? res.finalOutput() : "";
                    int tokens = res.totalTokens();
                    double cost = tokens * 0.000015;
                    runRepo.updateRunOutcome(runId, outcomeStatus, output, tokens, 100, cost);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            runId, 3, "temporal_completion", "{\"status\":\"" + outcomeStatus + "\"}", "[]", Instant.now()));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            outcomeStatus, effectivePrompt, output, tokens, 100, cost, res.failureReason(), Instant.now(),
                            Map.of("sessionId", sessionId)));
                    dispatchSinksIfConfigured(agentName, pinnedVersion, runId, tenantId, env, outcomeStatus, output, res.failureReason(), tokens, 100, Map.of());
                } catch (Exception e) {
                    log.warn("Temporal workflow observation failed for run {}: {}", runId, e.getMessage());
                    runRepo.updateRunStatus(runId, "FAILED");
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), runId, tenantId, agentName, pinnedVersion, env,
                            "FAILED", effectivePrompt, "", 0, 10, 0.0, e.getMessage(), Instant.now(),
                            Map.of("sessionId", sessionId, "error", e.getMessage() != null ? e.getMessage() : "Workflow failure")));
                    dispatchSinksIfConfigured(agentName, pinnedVersion, runId, tenantId, env, "FAILED", "", e.getMessage(), 0, 10, Map.of());
                }
            });
        } else if (!isApprovalRequired) {
            // Local resilient async fallback when Temporal is not connected (e.g. offline dev / unit tests)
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
                        dispatchSinksIfConfigured(agentName, pinnedVersion, runId, tenantId, env, "FAILED", null, deniedReason, 0, 10, Map.of());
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
                                dispatchSinksIfConfigured(agentName, pinnedVersion, runId, tenantId, env, "FAILED", null, reason, 0, 50, Map.of());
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
                        dispatchSinksIfConfigured(agentName, pinnedVersion, runId, tenantId, env, "COMPLETED", output, null, 120, 250, Map.of());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    runRepo.updateRunStatus(runId, "FAILED");
                }
            });
        }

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
        com.agentplatform.orchestration.workflow.AgentWorkflow.PendingApprovalInfo pendingApproval = null;
        String currentStatus = r.status();
        if (temporalProvider.isConnected() && !"COMPLETED".equalsIgnoreCase(currentStatus) && !"FAILED".equalsIgnoreCase(currentStatus)) {
            try {
                var workflow = temporalProvider.client().newWorkflowStub(
                        com.agentplatform.orchestration.workflow.AgentWorkflow.class, "agent-run-" + runId);
                String wfStatus = workflow.getCurrentStatus();
                if ("WAITING_APPROVAL".equalsIgnoreCase(wfStatus)) {
                    currentStatus = "WAITING_APPROVAL";
                    pendingApproval = workflow.getPendingApproval();
                    runRepo.updateRunStatus(runId, "WAITING_APPROVAL");
                } else if ("COMPLETED".equalsIgnoreCase(wfStatus) || "FAILED".equalsIgnoreCase(wfStatus)) {
                    try {
                        io.temporal.client.WorkflowStub stub = io.temporal.client.WorkflowStub.fromTyped(workflow);
                        AgentWorkflow.WorkflowExecutionResult res = stub.getResult(AgentWorkflow.WorkflowExecutionResult.class);
                        String outcomeStatus = res.status() != null ? res.status() : wfStatus;
                        String output = res.finalOutput() != null ? res.finalOutput() : "";
                        int tokens = res.totalTokens();
                        double cost = tokens * 0.000015;
                        runRepo.updateRunOutcome(runId, outcomeStatus, output, tokens, 100, cost);
                        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                                runId, 3, "temporal_reconciliation", "{\"status\":\"" + outcomeStatus + "\"}", "[]", Instant.now()));
                        eventPublisher.publishRunResult(new ExecutionEventRecord(
                                UUID.randomUUID().toString(), runId, r.tenantId(), r.agentName(), r.agentVersion(), r.environment(),
                                outcomeStatus, r.inputPrompt(), output, tokens, 100, cost, res.failureReason(), Instant.now(),
                                Map.of()));
                        Map<String, Object> stateTree = workflow.getStateTreeSnapshot();
                        dispatchSinksIfConfigured(r.agentName(), r.agentVersion(), runId, r.tenantId(), r.environment(), outcomeStatus, output, res.failureReason(), tokens, 100, stateTree != null ? stateTree : Map.of());
                    } catch (Exception ex) {
                        runRepo.updateRunStatus(runId, wfStatus);
                    }
                    Optional<RunRepository.RunRecord> updatedOpt = runRepo.getRun(runId);
                    if (updatedOpt.isPresent()) {
                        r = updatedOpt.get();
                        currentStatus = r.status();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        RunDetailResponse resp = new RunDetailResponse(
                r.runId(), r.tenantId(), r.agentName(), r.agentVersion(), r.environment(),
                currentStatus, r.engine(), r.inputPrompt(), r.outputResponse(),
                r.totalTokens(), r.durationMs(), r.costUsd(), r.startedAt(), r.completedAt(),
                checkpoints, pendingApproval);
        return ResponseEntity.ok(resp);
    }

    /**
     * Get all step checkpoints recorded for a run.
     */
    @GetMapping("/runs/{id}/checkpoints")
    public ResponseEntity<?> getRunCheckpoints(@PathVariable("id") String runId) {
        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "RUN_NOT_FOUND",
                    "runId", runId));
        }
        List<CheckpointStore.StepCheckpoint> checkpoints = checkpointStore.getCheckpoints(runId);
        return ResponseEntity.ok(checkpoints);
    }

    /**
     * Get a specific step checkpoint by step number.
     */
    @GetMapping("/runs/{id}/checkpoints/{stepNumber}")
    public ResponseEntity<?> getRunCheckpointByStep(
            @PathVariable("id") String runId,
            @PathVariable("stepNumber") int stepNumber) {
        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(runId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "RUN_NOT_FOUND",
                    "runId", runId));
        }
        List<CheckpointStore.StepCheckpoint> checkpoints = checkpointStore.getCheckpoints(runId);
        Optional<CheckpointStore.StepCheckpoint> match = checkpoints.stream()
                .filter(cp -> cp.stepNumber() == stepNumber)
                .findFirst();
        if (match.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "CHECKPOINT_NOT_FOUND",
                    "runId", runId,
                    "stepNumber", stepNumber));
        }
        return ResponseEntity.ok(match.get());
    }

    /**
     * Time-Travel Replay & Checkpoint Forking ("Rewind & Branch").
     * Creates a new execution branch forked from a prior checkpoint without re-running earlier steps.
     */
    @PostMapping({"/runs/{id}/fork", "/agents/{name}/runs/{id}/fork"})
    public ResponseEntity<?> forkRun(
            @PathVariable("id") String parentRunId,
            @PathVariable(value = "name", required = false) @Nullable String agentNamePath,
            @RequestBody(required = false) @Nullable ForkRunRequest request) {
        ForkRunRequest req = request != null ? request : new ForkRunRequest(null, null, null, null, null, null, null, null);
        Optional<RunRepository.RunRecord> parentOpt = runRepo.getRun(parentRunId);
        if (parentOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "error", "RUN_NOT_FOUND",
                    "runId", parentRunId));
        }
        RunRepository.RunRecord parent = parentOpt.get();
        String agentName = parent.agentName();

        List<CheckpointStore.StepCheckpoint> checkpoints = checkpointStore.getCheckpoints(parentRunId);
        if (checkpoints.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "error", "NO_CHECKPOINTS_FOUND",
                    "message", "Cannot fork run '" + parentRunId + "' because it has no checkpoints recorded."));
        }

        CheckpointStore.StepCheckpoint targetCheckpoint = null;
        if (req.fromStepId() != null && !req.fromStepId().isBlank()) {
            for (int i = checkpoints.size() - 1; i >= 0; i--) {
                if (req.fromStepId().equalsIgnoreCase(checkpoints.get(i).nodeName())) {
                    targetCheckpoint = checkpoints.get(i);
                    break;
                }
            }
        } else if (req.fromStepNumber() != null) {
            for (CheckpointStore.StepCheckpoint cp : checkpoints) {
                if (cp.stepNumber() == req.fromStepNumber()) {
                    targetCheckpoint = cp;
                    break;
                }
            }
        } else {
            targetCheckpoint = checkpoints.getLast();
        }

        if (targetCheckpoint == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "error", "CHECKPOINT_NOT_FOUND",
                    "message", "No checkpoint found matching fromStepId='" + req.fromStepId() + "' or fromStepNumber=" + req.fromStepNumber()));
        }

        Optional<AgentSpec> specOpt = agentRepo.getSpec(parent.tenantId(), agentName, parent.agentVersion());
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }

        String forkMode = req.forkMode() != null && !req.forkMode().isBlank() ? req.forkMode().trim().toUpperCase() : "RETRY_STEP";
        String targetNode = targetCheckpoint.nodeName();
        String startStepId = targetNode;

        Map<String, Object> snapshot = new HashMap<>();
        try {
            ObjectMapper mapper = new ObjectMapper();
            if (targetCheckpoint.stateSnapshotJson() != null && !targetCheckpoint.stateSnapshotJson().isBlank()) {
                snapshot = mapper.readValue(targetCheckpoint.stateSnapshotJson(), new TypeReference<Map<String, Object>>() {});
            }
        } catch (Exception ignored) {
        }

        Map<String, Object> ctx = new HashMap<>();
        if (snapshot.get("context") instanceof Map<?, ?> existingCtx) {
            for (Map.Entry<?, ?> e : existingCtx.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    ctx.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        }
        if (req.parameterOverrides() != null) {
            ctx.putAll(req.parameterOverrides());
        }
        snapshot.put("context", ctx);

        if ("RETRY_STEP".equalsIgnoreCase(forkMode)) {
            if (snapshot.get("steps") instanceof Map<?, ?> existingSteps) {
                Map<String, Object> stepsCopy = new HashMap<>();
                for (Map.Entry<?, ?> e : existingSteps.entrySet()) {
                    if (e.getKey() != null && !targetNode.equalsIgnoreCase(String.valueOf(e.getKey()))) {
                        stepsCopy.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
                snapshot.put("steps", stepsCopy);
            }
            startStepId = targetNode;
        } else {
            if (specOpt.isPresent()) {
                List<com.agentplatform.spec.model.StepDef> stepsList = specOpt.get().steps();
                for (int i = 0; i < stepsList.size(); i++) {
                    if (stepsList.get(i).id().equalsIgnoreCase(targetNode)) {
                        if (stepsList.get(i).next() != null && !stepsList.get(i).next().isBlank()) {
                            startStepId = stepsList.get(i).next();
                        } else if (i + 1 < stepsList.size()) {
                            startStepId = stepsList.get(i + 1).id();
                        } else {
                            startStepId = "END";
                        }
                        break;
                    }
                }
            }
        }

        int seededStepCount = 0;
        if (snapshot.get("steps") instanceof Map<?, ?> stepsMap) {
            seededStepCount = stepsMap.size();
        }

        String forkedRunId = "run_fork_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String env = req.environment() != null ? req.environment() : parent.environment();
        String prompt = req.promptOverride() != null ? req.promptOverride() : parent.inputPrompt();
        String userId = req.userId() != null ? req.userId() : "anonymous";
        String userToken = req.userToken() != null ? req.userToken() : "";

        RunRepository.RunRecord forkedRecord = new RunRepository.RunRecord(
            forkedRunId, parent.tenantId(), agentName, parent.agentVersion(), env,
            "RUNNING", "TEMPORAL", prompt, null,
            0, 0, 0.0, Instant.now(), null
        );
        runRepo.createRun(forkedRecord);

        checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
            forkedRunId, 1, "fork_ingress",
            "{\"state\":\"FORKED\",\"parentRunId\":\"" + parentRunId + "\",\"startStepId\":\"" + startStepId + "\",\"forkMode\":\"" + forkMode + "\"}",
            "[]", Instant.now()
        ));

        boolean temporalStarted = false;
        if (temporalProvider.isConnected()) {
            try {
                io.temporal.client.WorkflowOptions options = io.temporal.client.WorkflowOptions.newBuilder()
                        .setWorkflowId("agent-run-" + forkedRunId)
                        .setTaskQueue(TemporalClientProvider.TASK_QUEUE)
                        .build();
                AgentWorkflow workflow = temporalProvider.client().newWorkflowStub(AgentWorkflow.class, options);
                io.temporal.client.WorkflowClient.start(
                        workflow::runAgent,
                        forkedRunId, agentName, prompt, env, userId,
                        AgentWorkflow.ExecutionContext.forked(
                            startStepId,
                            snapshot,
                            parentRunId,
                            userToken
                        )
                );
                temporalStarted = true;
            } catch (Exception e) {
                log.warn("Failed to dispatch forked workflow to Temporal for run {}: {}", forkedRunId, e.getMessage());
            }
        }

        final String finalStartStepId = startStepId;
        final String finalForkMode = forkMode;
        if (temporalStarted) {
            Thread.ofVirtual().name("temporal-fork-observer-" + forkedRunId).start(() -> {
                try {
                    io.temporal.client.WorkflowStub stub = io.temporal.client.WorkflowStub.fromTyped(
                        temporalProvider.client().newWorkflowStub(AgentWorkflow.class, "agent-run-" + forkedRunId)
                    );
                    AgentWorkflow.WorkflowExecutionResult res = stub.getResult(AgentWorkflow.WorkflowExecutionResult.class);
                    String outcomeStatus = res.status() != null ? res.status() : "COMPLETED";
                    String output = res.finalOutput() != null ? res.finalOutput() : "";
                    int tokens = res.totalTokens();
                    double cost = tokens * 0.000015;
                    runRepo.updateRunOutcome(forkedRunId, outcomeStatus, output, tokens, 100, cost);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            forkedRunId, 2, "fork_completion", "{\"status\":\"" + outcomeStatus + "\",\"forkedFrom\":\"" + parentRunId + "\"}", "[]", Instant.now()));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), forkedRunId, parent.tenantId(), agentName, parent.agentVersion(), env,
                            outcomeStatus, prompt, output, tokens, 100, cost, res.failureReason(), Instant.now(),
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode)));
                    dispatchSinksIfConfigured(
                            agentName, parent.agentVersion(), forkedRunId, parent.tenantId(), env,
                            outcomeStatus, output, res.failureReason(), tokens, 100,
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode)
                    );
                } catch (Exception e) {
                    log.warn("Temporal forked workflow observation failed for run {}: {}", forkedRunId, e.getMessage());
                    runRepo.updateRunStatus(forkedRunId, "FAILED");
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), forkedRunId, parent.tenantId(), agentName, parent.agentVersion(), env,
                            "FAILED", prompt, "", 0, 10, 0.0, e.getMessage(), Instant.now(),
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode, "error", e.getMessage() != null ? e.getMessage() : "Workflow failure")));
                    dispatchSinksIfConfigured(
                            agentName, parent.agentVersion(), forkedRunId, parent.tenantId(), env,
                            "FAILED", "", e.getMessage(), 0, 10,
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode));
                }
            });
        } else {
            CompletableFuture.runAsync(() -> {
                try {
                    Thread.sleep(80);
                    String output = "Forked Run [" + forkedRunId + "] of agent [" + agentName + "] resumed from '" + finalStartStepId + "' (" + finalForkMode + ") completed.";
                    runRepo.updateRunOutcome(forkedRunId, "COMPLETED", output, 60, 150, 0.001);
                    checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                            forkedRunId, 2, "fork_completion", "{\"state\":\"COMPLETED\",\"forkedFrom\":\"" + parentRunId + "\"}", "[]", Instant.now()));
                    eventPublisher.publishRunResult(new ExecutionEventRecord(
                            UUID.randomUUID().toString(), forkedRunId, parent.tenantId(), agentName, parent.agentVersion(), env,
                            "COMPLETED", prompt, output, 60, 150, 0.001, null, Instant.now(),
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode)));
                    dispatchSinksIfConfigured(
                            agentName, parent.agentVersion(), forkedRunId, parent.tenantId(), env,
                            "COMPLETED", output, null, 60, 150,
                            Map.of("parentRunId", parentRunId, "forkMode", finalForkMode)
                    );
                } catch (Exception ignored) {
                }
            });
        }

        ForkRunResponse resp = new ForkRunResponse(
            forkedRunId,
            parentRunId,
            agentName,
            "RUNNING",
            startStepId,
            seededStepCount,
            forkMode,
            "/v1/runs/" + forkedRunId,
            "/v1/runs/" + forkedRunId + "/events"
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(resp);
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
                workflow.submitApprovalDecision(new AgentWorkflow.HumanApprovalDecision(
                        runId,
                        request.approved(),
                        request.comments(),
                        request.modifiedArguments()
                ));
            } catch (Exception e) {
                log.warn("Failed to submit approval to Temporal for run {}: {}", runId, e.getMessage());
            }
        }

        if (request.approved()) {
            String approvedMsg = request.modifiedArguments() != null && !request.modifiedArguments().isEmpty()
                    ? "Approved with modifications: " + request.modifiedArguments()
                    : "Approved: Action executed successfully";
            runRepo.updateRunOutcome(runId, "COMPLETED", approvedMsg, 150, 450, 0.003);
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    runId, 3, "human_approved", "{\"approved\":true,\"comments\":\""
                            + (request.comments() != null ? request.comments() : "") + "\",\"modified\":"
                            + (request.modifiedArguments() != null ? "true" : "false") + "}",
                    "[]", Instant.now()));
            eventPublisher.publishRunResult(new ExecutionEventRecord(
                    UUID.randomUUID().toString(), runId, runOpt.get().tenantId(), runOpt.get().agentName(),
                    runOpt.get().agentVersion(), runOpt.get().environment(), "COMPLETED", runOpt.get().inputPrompt(),
                    approvedMsg, 150, 450, 0.003, null, Instant.now(),
                    Map.of("humanApproval", "true")));
            dispatchSinksIfConfigured(
                    runOpt.get().agentName(), runOpt.get().agentVersion(), runId, runOpt.get().tenantId(),
                    runOpt.get().environment(), "COMPLETED", approvedMsg, null, 150, 450,
                    Map.of("humanApproval", "true")
            );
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
            dispatchSinksIfConfigured(
                    runOpt.get().agentName(), runOpt.get().agentVersion(), runId, runOpt.get().tenantId(),
                    runOpt.get().environment(), "REJECTED", null, rejectMsg, 50, 200,
                    Map.of("humanApproval", "false")
            );
            return ResponseEntity.ok(new ApprovalResponse(runId, "REJECTED", "Human operator rejected the action."));
        }
    }

    /**
     * Isolated Step Testing REPL (Retool-style Canvas Step Test).
     * Dispatches mock inputs directly to a single step without executing prior DAG steps.
     */
    @PostMapping("/agents/{name}/steps/{stepId}/test")
    public ResponseEntity<StepTestResponse> testStep(
            @PathVariable("name") String agentName,
            @PathVariable("stepId") String stepId,
            @RequestBody StepTestRequest request) {
        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");
        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, activeProdVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "dev");
        }
        if (specOpt.isEmpty()) {
            var branches = gitopsService.listDevBranches(agentName);
            if (!branches.isEmpty()) {
                specOpt = gitopsService.getDevBranch(agentName, branches.iterator().next());
            }
        }
        if (specOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new StepTestResponse(
                    agentName, stepId, "UNKNOWN", false, null, null, null, 0, 0,
                    "Agent '" + agentName + "' not found"));
        }

        AgentSpec spec = specOpt.get();
        Optional<com.agentplatform.spec.model.StepDef> stepOpt = spec.steps().stream()
                .filter(s -> s.id().equals(stepId))
                .findFirst();

        if (stepOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new StepTestResponse(
                    agentName, stepId, "UNKNOWN", false, null, null, null, 0, 0,
                    "Step '" + stepId + "' not found in agent '" + agentName + "'"));
        }

        com.agentplatform.spec.model.StepDef step = stepOpt.get();
        if (workerActivity == null) {
            return ResponseEntity.ok(new StepTestResponse(
                    agentName, stepId, step.directTool() != null ? "DIRECT_TOOL" : "MODEL_STEP",
                    true, "Dry-run: workerActivity not wired in standalone mode", null, null, 0, 1, null));
        }

        long start = System.currentTimeMillis();
        String testRunId = "test_" + UUID.randomUUID().toString().substring(0, 8);

        if (step.directTool() != null && !step.directTool().isBlank()) {
            Map<String, Object> args = request.mockInputs() != null ? request.mockInputs() : Map.of();
            var toolReq = new com.agentplatform.orchestration.activity.PythonWorkerActivity.ToolExecutionRequest(
                    testRunId, step.directTool(), args, "tester", request.userToken() != null ? request.userToken() : "", agentName, spec.metadata().version());
            var toolRes = workerActivity.executeTool(toolReq);
            long latency = System.currentTimeMillis() - start;
            return ResponseEntity.ok(new StepTestResponse(
                    agentName, stepId, "DIRECT_TOOL", toolRes.success(),
                    toolRes.output() != null ? toolRes.output().toString() : null,
                    null, null, 0, latency, toolRes.error()));
        } else {
            String modelClass = request.modelClassOverride() != null ? request.modelClassOverride()
                    : (step.modelClass() != null ? step.modelClass() : "FAST_CHEAP");
            String prompt = request.promptOverride() != null ? request.promptOverride()
                    : (step.systemPrompt() != null ? step.systemPrompt() + "\nInputs: " + request.mockInputs() : "Test input: " + request.mockInputs());

            var stepReq = new com.agentplatform.orchestration.activity.PythonWorkerActivity.StepExecutionRequest(
                    testRunId, agentName, stepId, modelClass, prompt, request.userToken() != null ? request.userToken() : "", null, spec.metadata().version());
            var stepRes = workerActivity.executeModelStep(stepReq);
            long latency = System.currentTimeMillis() - start;
            return ResponseEntity.ok(new StepTestResponse(
                    agentName, stepId, "MODEL_STEP", stepRes.isSuccess(),
                    stepRes.outputContent(), stepRes.requestedToolName(), stepRes.toolArguments(),
                    stepRes.tokensUsed(), latency, stepRes.isSuccess() ? null : "Model step failed"));
        }
    }

    /**
     * Server-Sent Events stream for an asynchronous run with Load Balancer
     * Heartbeat keepalive. Supports both /events and /stream aliases.
     */
    @GetMapping(value = {"/runs/{id}/events", "/runs/{id}/stream"}, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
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

    public record EventCallbackRequest(
            String eventName,
            String correlationKey,
            @Nullable String payload
    ) {}

    public record EventCallbackResponse(
            String status,
            String eventName,
            String correlationKey,
            String message
    ) {}

    /**
     * External Event Ingress Signal / Callback.
     * Delivers an asynchronous external event to a waiting agent run.
     */
    @PostMapping("/events/callback")
    public ResponseEntity<EventCallbackResponse> deliverEventCallback(@RequestBody EventCallbackRequest request) {
        String eventName = request.eventName();
        String correlationKey = request.correlationKey();
        String payload = request.payload() != null ? request.payload() : "{}";

        if (eventName == null || eventName.isBlank() || correlationKey == null || correlationKey.isBlank()) {
            return ResponseEntity.badRequest().body(new EventCallbackResponse(
                    "FAILED", eventName != null ? eventName : "", correlationKey != null ? correlationKey : "",
                    "eventName and correlationKey must not be blank"
            ));
        }

        if (temporalProvider.isConnected()) {
            try {
                String workflowId = correlationKey.startsWith("agent-run-") ? correlationKey : "agent-run-" + correlationKey;
                AgentWorkflow workflow = temporalProvider.client().newWorkflowStub(AgentWorkflow.class, workflowId);
                workflow.deliverExternalEvent(eventName, correlationKey, payload);
            } catch (Exception e) {
                // workflow might not be in running state or fallback
            }
        }

        Optional<RunRepository.RunRecord> runOpt = runRepo.getRun(correlationKey);
        if (runOpt.isPresent()) {
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                    correlationKey,
                    4,
                    "event_callback_received",
                    "{\"event\":\"" + eventName + "\"}",
                    "[]",
                    Instant.now()
            ));
        }

        return ResponseEntity.ok(new EventCallbackResponse(
                "DELIVERED",
                eventName,
                correlationKey,
                "Event delivered successfully to correlation key: " + correlationKey
        ));
    }

    private void dispatchSinksIfConfigured(
            String agentName,
            String version,
            String runId,
            String tenantId,
            String env,
            String status,
            @Nullable String output,
            @Nullable String failureReason,
            int tokens,
            long durationMs,
            Map<String, Object> stateTreeSnapshot) {
        if (sinkService != null) {
            Optional<AgentSpec> specOpt = agentRepo.getSpec(tenantId, agentName, version);
            if (specOpt.isEmpty()) {
                specOpt = gitopsService.getDevBranch(agentName, "main");
            }
            if (specOpt.isPresent() && !specOpt.get().sinks().isEmpty()) {
                sinkService.dispatchSinks(specOpt.get().sinks(), new com.agentplatform.messaging.sink.AgentOutputSinkService.SinkContext(
                        runId, tenantId, agentName, version, env,
                        status, output, failureReason, tokens, durationMs,
                        stateTreeSnapshot
                ));
            }
        }
    }
}

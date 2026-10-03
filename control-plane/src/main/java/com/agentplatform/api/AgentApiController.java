package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.PreDeploymentHealthValidationException;
import com.agentplatform.lifecycle.PromotionConflictException;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.spec.model.AgentSpec;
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
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final OpenTelemetryGenAIService telemetryService;

    public AgentApiController(
        AgentRepository agentRepo,
        RunRepository runRepo,
        GitOpsSyncService gitopsService,
        SessionRouter sessionRouter,
        OpenTelemetryGenAIService telemetryService
    ) {
        this.agentRepo = agentRepo;
        this.runRepo = runRepo;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.telemetryService = telemetryService;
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
}

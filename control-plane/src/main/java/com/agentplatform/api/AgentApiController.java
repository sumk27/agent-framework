package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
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
        } catch (PromotionConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", "PROMOTION_CONFLICT",
                "message", e.getMessage()
            ));
        }
    }
}

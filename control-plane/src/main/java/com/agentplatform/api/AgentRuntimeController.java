package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.llm.OutputSchemaValidator;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;

/**
 * Universal Agent Runtime Controller.
 * Provides drop-in OpenAI-compatible Chat Completions and Server-Sent Events (SSE) streaming.
 */
@RestController
@RequestMapping("/v1")
public class AgentRuntimeController {

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final LLMProviderService llmService;
    private final OpenTelemetryGenAIService telemetryService;

    public AgentRuntimeController(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        SessionRouter sessionRouter,
        LLMProviderService llmService,
        OpenTelemetryGenAIService telemetryService
    ) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.llmService = llmService;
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

        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion, agentRepo);

        // 2. Extract user query
        String userQuery = request.messages().isEmpty() ? "" :
            request.messages().get(request.messages().size() - 1).getOrDefault("content", "");

        // 3. Resolve ModelClassDef and generate response via LLMProviderService
        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        ModelClassDef modelClass = specOpt
            .flatMap(s -> s.modelClasses().values().stream().findFirst())
            .orElseGet(() -> {
                String lower = agentName.toLowerCase(Locale.ROOT);
                if (lower.contains("llama") || lower.contains("deepseek") || lower.contains("qwen")
                    || lower.contains("mistral") || lower.contains("ollama") || lower.contains("local")) {
                    return new ModelClassDef("ollama", agentName, 0.7, 1.0, 1000, List.of(), null);
                } else if (lower.contains("claude") || lower.contains("anthropic")) {
                    return new ModelClassDef("anthropic", agentName, 0.7, 1.0, 1000, List.of(), null);
                } else if (lower.contains("gemini")) {
                    return new ModelClassDef("gemini", agentName, 0.7, 1.0, 1000, List.of(), null);
                }
                return new ModelClassDef("openai", "gpt-4o-mini", 0.7, 1.0, 1000, List.of(), null);
            });

        String resolvedSystemPrompt = specOpt.map(s -> {
            if (s.instructions() != null && !s.instructions().isBlank()) {
                return s.instructions();
            }
            if (!s.steps().isEmpty() && s.steps().get(0).systemPrompt() != null) {
                return s.steps().get(0).systemPrompt();
            }
            return null;
        }).orElse(null);

        Double stepTemp = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.temperature() != null).map(com.agentplatform.spec.model.StepDef::temperature).findFirst())
            .orElse(null);
        double temp = request.temperature() != null ? request.temperature() :
            (stepTemp != null ? stepTemp : modelClass.effectiveTemperature());
        LLMRequest baseReq = new LLMRequest(
            userQuery, request.messages(), modelClass, resolvedSystemPrompt, temp, 1000
        );

        Map<String, Object> outputSchema = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.outputSchema() != null && !st.outputSchema().isEmpty()).map(st -> st.outputSchema()).findFirst())
            .orElse(Map.of());

        LLMResponse llmResp;
        if (!outputSchema.isEmpty()) {
            OutputSchemaValidator validator = new OutputSchemaValidator();
            OutputSchemaValidator.FeedbackExecutionResult feedbackResult = validator.executeWithFeedback(
                baseReq, llmService, outputSchema, 2
            );
            llmResp = feedbackResult.response();
        } else {
            llmResp = llmService.generate(baseReq);
        }

        String responseText = "Agent [" + agentName + "@v" + pinnedVersion + "]: " + llmResp.content();
        String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);

        // Record telemetry
        telemetryService.recordSpan(new OpenTelemetryGenAIService.GenAISpan(
            UUID.randomUUID().toString(), UUID.randomUUID().toString(), agentName,
            llmResp.modelUsed(), llmResp.promptTokens(), llmResp.completionTokens(),
            llmResp.latencyMs(), llmResp.costUsd(), null,
            Map.of("sessionId", sessionId, "provider", llmResp.providerUsed())
        ));

        ChatCompletionResponse response = new ChatCompletionResponse(
            runId, "chat.completion", System.currentTimeMillis() / 1000,
            agentName,
            List.of(new ChatCompletionResponse.Choice(0, Map.of("role", "assistant", "content", responseText), "stop")),
            new ChatCompletionResponse.Usage(llmResp.promptTokens(), llmResp.completionTokens(), llmResp.totalTokens())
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

        String activeProdVersion = gitopsService.getProdHead(agentName)
            .map(GitOpsSyncService.ProdHead::currentVersion)
            .orElse("1.0.0");
        String pinnedVersion = sessionRouter.resolveVersion(sessId, agentName, activeProdVersion, agentRepo);

        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        ModelClassDef modelClass = specOpt
            .flatMap(s -> s.modelClasses().values().stream().findFirst())
            .orElseGet(() -> new ModelClassDef("openai", "gpt-4o-mini", 0.7, 1.0, 1000, List.of(), null));

        try {
            emitter.send(SseEmitter.event().name("status")
                .data(Map.of("state", "STARTING", "agent", agentName, "model", modelClass.modelName())));
        } catch (IOException e) {
            emitter.completeWithError(e);
            return emitter;
        }

        String resolvedSystemPrompt = specOpt.map(s -> {
            if (s.instructions() != null && !s.instructions().isBlank()) {
                return s.instructions();
            }
            if (!s.steps().isEmpty() && s.steps().get(0).systemPrompt() != null) {
                return s.steps().get(0).systemPrompt();
            }
            return null;
        }).orElse(null);

        Double stepTempStream = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.temperature() != null).map(com.agentplatform.spec.model.StepDef::temperature).findFirst())
            .orElse(null);
        double streamTemp = stepTempStream != null ? stepTempStream : modelClass.effectiveTemperature();

        llmService.stream(
            new LLMRequest(prompt, List.of(Map.of("role", "user", "content", prompt)), modelClass, resolvedSystemPrompt, streamTemp, 1000),
            chunk -> {
                try {
                    emitter.send(SseEmitter.event().name("token").data(Map.of("chunk", chunk)));
                } catch (IOException e) {
                    emitter.completeWithError(e);
                }
            },
            () -> {
                try {
                    emitter.send(SseEmitter.event().name("done").data(Map.of("status", "COMPLETED", "sessionId", sessId)));
                    emitter.complete();
                } catch (IOException e) {
                    emitter.completeWithError(e);
                }
            },
            emitter::completeWithError
        );

        return emitter;
    }
}

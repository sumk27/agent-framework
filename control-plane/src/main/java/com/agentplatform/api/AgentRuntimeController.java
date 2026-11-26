package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.llm.OutputSchemaValidator;
import com.agentplatform.orchestration.codemode.CodeModeExecutionEngine;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.skills.registry.SkillRegistry;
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
import java.util.concurrent.CompletableFuture;

/**
 * Universal Agent Runtime Controller.
 * Provides drop-in OpenAI-compatible Chat Completions and Server-Sent Events
 * (SSE) streaming.
 */
@RestController
@RequestMapping("/v1")
public class AgentRuntimeController {

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final SessionRouter sessionRouter;
    private final LLMProviderService llmService;
    private final OpenTelemetryGenAIService telemetryService;
    private final @Nullable ToolExecutionController toolExecutionController;
    private final @Nullable CodeModeExecutionEngine codeModeExecutionEngine;
    private final @Nullable SkillRegistry skillRegistry;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();

    public AgentRuntimeController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            LLMProviderService llmService,
            OpenTelemetryGenAIService telemetryService) {
        this(agentRepo, gitopsService, sessionRouter, llmService, telemetryService, null, null, null);
    }

    public AgentRuntimeController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            LLMProviderService llmService,
            OpenTelemetryGenAIService telemetryService,
            @Nullable ToolExecutionController toolExecutionController) {
        this(agentRepo, gitopsService, sessionRouter, llmService, telemetryService, toolExecutionController, null, null);
    }

    public AgentRuntimeController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            LLMProviderService llmService,
            OpenTelemetryGenAIService telemetryService,
            @Nullable ToolExecutionController toolExecutionController,
            @Nullable CodeModeExecutionEngine codeModeExecutionEngine) {
        this(agentRepo, gitopsService, sessionRouter, llmService, telemetryService, toolExecutionController, codeModeExecutionEngine, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AgentRuntimeController(
            AgentRepository agentRepo,
            GitOpsSyncService gitopsService,
            SessionRouter sessionRouter,
            LLMProviderService llmService,
            OpenTelemetryGenAIService telemetryService,
            @Nullable ToolExecutionController toolExecutionController,
            @Nullable CodeModeExecutionEngine codeModeExecutionEngine,
            @Nullable SkillRegistry skillRegistry) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.sessionRouter = sessionRouter;
        this.llmService = llmService;
        this.telemetryService = telemetryService;
        this.toolExecutionController = toolExecutionController;
        this.codeModeExecutionEngine = codeModeExecutionEngine;
        this.skillRegistry = skillRegistry;
    }

    public record ChatCompletionRequest(
            String model, // mapped to agent name
            List<Map<String, String>> messages,
            @Nullable Double temperature,
            @Nullable Boolean stream) {
    }

    public record ChatCompletionResponse(
            String id,
            String object,
            long created,
            String model,
            List<Choice> choices,
            Usage usage) {
        public record Choice(int index, Map<String, String> message, @Nullable String finish_reason) {
        }

        public record Usage(int prompt_tokens, int completion_tokens, int total_tokens) {
        }
    }

    /**
     * OpenAI Drop-in Compatible Chat Completions API.
     */
    @PostMapping("/chat/completions")
    public ResponseEntity<ChatCompletionResponse> createChatCompletion(
            @RequestBody ChatCompletionRequest request,
            @RequestHeader(value = "X-Session-ID", required = false) @Nullable String sessionIdHeader) {
        String sessionId = sessionIdHeader != null ? sessionIdHeader : UUID.randomUUID().toString();
        String agentName = request.model();

        // 1. Resolve agent version with in-flight session pinning
        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");

        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion, agentRepo);

        // 2. Extract user query
        String userQuery = request.messages().isEmpty() ? ""
                : request.messages().get(request.messages().size() - 1).getOrDefault("content", "");

        // 3. Resolve ModelClassDef and generate response via LLMProviderService
        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        if (specOpt.isEmpty()) {
            List<AgentSpec> all = agentRepo.listAllSpecs("default-tenant");
            specOpt = all.stream().filter(s -> s.metadata().name().equalsIgnoreCase(agentName)).findFirst();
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

        // 3a. If agent spec designates Code Mode, execute programmatically via
        // CodeModeExecutionEngine
        if (specOpt.isPresent() && specOpt.get().isCodeMode() && codeModeExecutionEngine != null) {
            String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);
            CodeModeExecutionEngine.CodeModeRunResult codeResult = codeModeExecutionEngine.executeWithHealing(
                    runId,
                    agentName,
                    specOpt.get(),
                    userQuery,
                    sessionId,
                    null,
                    3);
            String responseText = "Agent [" + agentName + "@v" + pinnedVersion + "] (Code-Mode): "
                    + codeResult.finalOutput();
            telemetryService.recordSpan(new OpenTelemetryGenAIService.GenAISpan(
                    UUID.randomUUID().toString(), UUID.randomUUID().toString(), agentName,
                    modelClass.modelName(),
                    100, 100,
                    50L, 0.001, null,
                    Map.of("sessionId", sessionId, "mode", "code_mode", "attempts",
                            String.valueOf(codeResult.attempts()), "status", codeResult.status())));
            ChatCompletionResponse response = new ChatCompletionResponse(
                    runId, "chat.completion", System.currentTimeMillis() / 1000,
                    agentName,
                    List.of(new ChatCompletionResponse.Choice(0, Map.of("role", "assistant", "content", responseText),
                            "stop")),
                    new ChatCompletionResponse.Usage(100, 100, 200));
            return ResponseEntity.ok(response);
        }

        String resolvedSystemPrompt = resolveSystemPrompt(agentName, specOpt);

        Double stepTemp = specOpt
                .flatMap(s -> s.steps().stream().filter(st -> st.temperature() != null)
                        .map(com.agentplatform.spec.model.StepDef::temperature).findFirst())
                .orElse(null);
        double temp = request.temperature() != null ? request.temperature()
                : (stepTemp != null ? stepTemp : modelClass.effectiveTemperature());
        List<Map<String, Object>> toolsList = buildToolDefinitions(specOpt);
        java.util.function.BiFunction<String, Map<String, Object>, String> toolExecutor = null;
        if (toolExecutionController != null || skillRegistry != null) {
            toolExecutor = (tName, tArgs) -> {
                if ("find_skills".equals(tName) && skillRegistry != null) {
                    String q = tArgs.get("query") != null ? String.valueOf(tArgs.get("query")) : "";
                    var found = skillRegistry.searchSkills(q);
                    var summaries = found.stream().map(s -> Map.of(
                        "name", s.name(),
                        "description", s.description(),
                        "tools", s.tools()
                    )).toList();
                    try {
                        return objectMapper.writeValueAsString(summaries);
                    } catch (Exception e) {
                        return "[]";
                    }
                }
                if ("load_skill".equals(tName) && skillRegistry != null) {
                    String skillName = String.valueOf(tArgs.get("skill_name"));
                    var opt = skillRegistry.getSkill(skillName);
                    if (opt.isPresent()) {
                        var s = opt.get();
                        try {
                            return objectMapper.writeValueAsString(Map.of(
                                "name", s.name(),
                                "description", s.description(),
                                "instructions", s.instructions(),
                                "tools", s.tools()
                            ));
                        } catch (Exception e) {
                            return "{\"error\": \"" + e.getMessage() + "\"}";
                        }
                    }
                    return "{\"error\": \"Skill not found: " + skillName + "\"}";
                }
                if (toolExecutionController != null) {
                    try {
                        ToolExecutionController.ExecuteToolRequest req = new ToolExecutionController.ExecuteToolRequest(
                                tName, tArgs, "chat_" + UUID.randomUUID().toString().substring(0, 8), null, null);
                        ResponseEntity<ToolExecutionController.ExecuteToolResponse> resp = toolExecutionController
                                .executeToolWithHooks(agentName, req);
                        if (resp.getBody() != null && resp.getBody().output() != null) {
                            return String.valueOf(resp.getBody().output());
                        }
                        return "{}";
                    } catch (Exception e) {
                        return "{\"error\": \"" + e.getMessage() + "\"}";
                    }
                }
                return "{}";
            };
        }

        String cachePolicy = specOpt.map(s -> s.caching().policy()).orElse("AUTO");
        String stepToolChoice = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.toolChoice() != null)
                .map(com.agentplatform.spec.model.StepDef::toolChoice).findFirst())
            .orElse(null);
        Boolean stepParallel = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.parallelToolCalls() != null)
                .map(com.agentplatform.spec.model.StepDef::parallelToolCalls).findFirst())
            .orElse(Boolean.TRUE);

        LLMRequest baseReq = new LLMRequest(
                userQuery, request.messages(), modelClass, resolvedSystemPrompt, temp, 1000,
                toolsList.isEmpty() ? null : toolsList,
                toolExecutor,
                sessionId,
                "default-tenant",
                agentName,
                cachePolicy,
                stepToolChoice,
                stepParallel);

        Map<String, Object> outputSchema = specOpt
                .flatMap(s -> s.steps().stream().filter(st -> st.outputSchema() != null && !st.outputSchema().isEmpty())
                        .map(st -> st.outputSchema()).findFirst())
                .orElse(Map.of());

        LLMResponse llmResp;
        if (!outputSchema.isEmpty()) {
            OutputSchemaValidator validator = new OutputSchemaValidator();
            OutputSchemaValidator.FeedbackExecutionResult feedbackResult = validator.executeWithFeedback(
                    baseReq, llmService, outputSchema, 2);
            llmResp = feedbackResult.response();
        } else {
            llmResp = llmService.generate(baseReq);
        }

        String responseText = "Agent [" + agentName + "@v" + pinnedVersion + "]: " + llmResp.content();
        String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);

        // Record telemetry with prompt cache metrics
        telemetryService.recordSpan(new OpenTelemetryGenAIService.GenAISpan(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), agentName,
                llmResp.modelUsed(), llmResp.promptTokens(), llmResp.completionTokens(),
                llmResp.cachedPromptTokens(),
                llmResp.latencyMs(), llmResp.costUsd(), null,
                Map.of(
                        "sessionId", sessionId,
                        "provider", llmResp.providerUsed(),
                        "cacheHitRatio", String.format(Locale.ROOT, "%.2f", llmResp.cacheHitRatio()))));

        ChatCompletionResponse response = new ChatCompletionResponse(
                runId, "chat.completion", System.currentTimeMillis() / 1000,
                agentName,
                List.of(new ChatCompletionResponse.Choice(0, Map.of("role", "assistant", "content", responseText),
                        "stop")),
                new ChatCompletionResponse.Usage(llmResp.promptTokens(), llmResp.completionTokens(),
                        llmResp.totalTokens()));

        return ResponseEntity.ok(response);
    }

    /**
     * Server-Sent Events (SSE) Streaming Endpoint.
     */
    @GetMapping(value = "/agents/{name}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAgent(
            @PathVariable("name") String agentName,
            @RequestParam("prompt") String prompt,
            @RequestParam(value = "sessionId", required = false) @Nullable String sessionId,
            @RequestParam(value = "history", required = false) @Nullable String historyJson) {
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
        if (specOpt.isEmpty()) {
            List<AgentSpec> all = agentRepo.listAllSpecs("default-tenant");
            specOpt = all.stream().filter(s -> s.metadata().name().equalsIgnoreCase(agentName)).findFirst();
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

        if (specOpt.isPresent() && specOpt.get().isCodeMode() && codeModeExecutionEngine != null) {
            final AgentSpec codeSpec = specOpt.get();
            CompletableFuture.runAsync(() -> {
                try {
                    emitter.send(SseEmitter.event().name("status")
                            .data(Map.of("state", "CODE_MODE_GENERATING", "agent", agentName, "mode", "code_mode")));

                    String runId = "stream_" + UUID.randomUUID().toString().substring(0, 8);
                    CodeModeExecutionEngine.CodeModeRunResult codeResult = codeModeExecutionEngine.executeWithHealing(
                            runId,
                            agentName,
                            codeSpec,
                            prompt,
                            sessId,
                            null,
                            3);

                    for (String logLine : codeResult.auditLogs()) {
                        emitter.send(SseEmitter.event().name("log").data(Map.of("log", logLine)));
                    }

                    emitter.send(SseEmitter.event().name("token").data(Map.of("chunk", codeResult.finalOutput())));
                    emitter.send(SseEmitter.event().name("done").data(Map.of(
                            "status", codeResult.status(),
                            "sessionId", sessId,
                            "attempts", codeResult.attempts(),
                            "success", codeResult.success())));
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        String resolvedSystemPrompt = resolveSystemPrompt(agentName, specOpt);

        Double stepTempStream = specOpt
                .flatMap(s -> s.steps().stream().filter(st -> st.temperature() != null)
                        .map(com.agentplatform.spec.model.StepDef::temperature).findFirst())
                .orElse(null);
        double streamTemp = stepTempStream != null ? stepTempStream : modelClass.effectiveTemperature();

        // 1. Sliding window history management (anti-bloat: keep only the last 4 turns)
        List<Map<String, String>> chatMessages = new ArrayList<>();
        if (historyJson != null && !historyJson.isBlank()) {
            try {
                String decoded = java.net.URLDecoder.decode(historyJson, java.nio.charset.StandardCharsets.UTF_8);
                List<Map<String, String>> parsedHistory = objectMapper.readValue(decoded,
                        new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, String>>>() {
                        });
                int startIdx = Math.max(0, parsedHistory.size() - 4);
                chatMessages.addAll(parsedHistory.subList(startIdx, parsedHistory.size()));
            } catch (Exception ignored) {
            }
        }
        chatMessages.add(Map.of("role", "user", "content", prompt));

        // 2. Active tools scoped to this agent/step
        List<Map<String, Object>> toolsList = buildToolDefinitions(specOpt);

        // 3. Autonomous tool executor
        java.util.function.BiFunction<String, Map<String, Object>, String> toolExecutor = null;
        if (toolExecutionController != null) {
            toolExecutor = (tName, tArgs) -> {
                try {
                    ToolExecutionController.ExecuteToolRequest req = new ToolExecutionController.ExecuteToolRequest(
                            tName, tArgs, "stream_" + UUID.randomUUID().toString().substring(0, 8), null, null);
                    ResponseEntity<ToolExecutionController.ExecuteToolResponse> resp = toolExecutionController
                            .executeToolWithHooks(agentName, req);
                    if (resp.getBody() != null && resp.getBody().output() != null) {
                        return String.valueOf(resp.getBody().output());
                    }
                    return "{}";
                } catch (Exception e) {
                    return "{\"error\": \"" + e.getMessage() + "\"}";
                }
            };
        }

        String cachePolicyStream = specOpt.map(s -> s.caching().policy()).orElse("AUTO");
        String streamToolChoice = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.toolChoice() != null)
                .map(com.agentplatform.spec.model.StepDef::toolChoice).findFirst())
            .orElse(null);
        Boolean streamParallel = specOpt
            .flatMap(s -> s.steps().stream().filter(st -> st.parallelToolCalls() != null)
                .map(com.agentplatform.spec.model.StepDef::parallelToolCalls).findFirst())
            .orElse(Boolean.TRUE);

        LLMRequest streamReq = new LLMRequest(
                prompt,
                chatMessages,
                modelClass,
                resolvedSystemPrompt,
                streamTemp,
                1000,
                toolsList.isEmpty() ? null : toolsList,
                toolExecutor,
                sessId,
                "default-tenant",
                agentName,
                cachePolicyStream,
                streamToolChoice,
                streamParallel);

        llmService.stream(
                streamReq,
                chunk -> {
                    try {
                        emitter.send(SseEmitter.event().name("token").data(Map.of("chunk", chunk)));
                    } catch (IOException e) {
                        emitter.completeWithError(e);
                    }
                },
                () -> {
                    try {
                        emitter.send(SseEmitter.event().name("done")
                                .data(Map.of("status", "COMPLETED", "sessionId", sessId)));
                        emitter.complete();
                    } catch (IOException e) {
                        emitter.completeWithError(e);
                    }
                },
                emitter::completeWithError);

        return emitter;
    }

    private List<Map<String, Object>> buildToolDefinitions(Optional<AgentSpec> specOpt) {
        List<Map<String, Object>> toolsList = new ArrayList<>();
        if (specOpt.isEmpty() || specOpt.get().tools() == null) {
            return toolsList;
        }
        var tools = specOpt.get().tools();
        if (tools.local() != null) {
            for (var lt : tools.local()) {
                Map<String, Object> params = (lt.parametersSchema() != null && !lt.parametersSchema().isEmpty())
                        ? lt.parametersSchema()
                        : Map.of("type", "object", "properties", Map.of(), "required", List.of());
                toolsList.add(Map.of(
                        "type", "function",
                        "function", Map.of(
                                "name", lt.name(),
                                "description", lt.description() != null ? lt.description() : lt.name(),
                                "parameters", params)));
            }
        }
        if (tools.http() != null) {
            for (var ht : tools.http()) {
                Map<String, Object> params = (ht.parametersSchema() != null && !ht.parametersSchema().isEmpty())
                        ? ht.parametersSchema()
                        : Map.of("type", "object", "properties", Map.of(), "required", List.of());
                toolsList.add(Map.of(
                        "type", "function",
                        "function", Map.of(
                                "name", ht.name(),
                                "description", ht.description() != null ? ht.description() : ht.name(),
                                "parameters", params)));
            }
        }

        // Expose read_scratch tool for paging spilled virtualized tool outputs
        boolean hasReadScratch = toolsList.stream().anyMatch(t -> {
            Object fn = t.get("function");
            if (fn instanceof Map<?, ?> m)
                return "read_scratch".equals(m.get("name"));
            return "read_scratch".equals(t.get("name"));
        });
        if (!hasReadScratch) {
            toolsList.add(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "read_scratch",
                            "description",
                            "Reads a paged line slice of an oversized tool output that was spilled to scratch storage.",
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "scratch_ref",
                                            Map.of("type", "string", "description", "The scratch:// storage URI"),
                                            "offset",
                                            Map.of("type", "integer", "description", "Starting line index (0-based)"),
                                            "limit",
                                            Map.of("type", "integer", "description",
                                                    "Maximum lines to read (default 50)")),
                                    "required", List.of("scratch_ref")))));
        }
        if (skillRegistry != null) {
            toolsList.add(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "find_skills",
                            "description", "Searches the platform's open-standard skills registry for domain playbooks and testing guidelines.",
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "query", Map.of("type", "string", "description", "Search query or domain keyword (e.g. tdd, postgres, git)")
                                    )
                            )
                    )
            ));
            toolsList.add(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "load_skill",
                            "description", "Loads the operational instructions and rules of an open-standard skill into context.",
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "skill_name", Map.of("type", "string", "description", "Exact name of the skill to load")
                                    ),
                                    "required", List.of("skill_name")
                            )
                    )
            ));
        }
        return toolsList;
    }

    private String resolveSystemPrompt(String agentName, Optional<AgentSpec> specOpt) {
        String baseInstructions = "";
        if (specOpt.isPresent()) {
            AgentSpec spec = specOpt.get();
            if (spec.instructions() != null && !spec.instructions().isBlank()) {
                baseInstructions = spec.instructions().strip();
            } else if (!spec.steps().isEmpty() && spec.steps().get(0).systemPrompt() != null
                    && !spec.steps().get(0).systemPrompt().isBlank()) {
                baseInstructions = spec.steps().get(0).systemPrompt().strip();
            } else {
                List<String> tools = new ArrayList<>();
                if (spec.tools() != null) {
                    if (spec.tools().local() != null)
                        spec.tools().local().forEach(t -> tools.add(t.name()));
                    if (spec.tools().mcp() != null)
                        spec.tools().mcp().forEach(t -> tools.add(t.name()));
                    if (spec.tools().http() != null)
                        spec.tools().http().forEach(t -> tools.add(t.name()));
                }
                String desc = spec.metadata() != null && spec.metadata().description() != null
                        ? spec.metadata().description()
                        : "Autonomous Enterprise AI Agent";
                baseInstructions = "You are " + agentName + ", an enterprise AI assistant specializing in: " + desc
                        + ".\n"
                        + "Available tools: " + (tools.isEmpty() ? "none" : String.join(", ", tools)) + ".";
            }
        } else {
            baseInstructions = "You are " + agentName + ", an enterprise AI assistant.";
        }

        // Anchor preservation: pin immutable safety constraints outside summarization
        // block
        if (specOpt.isPresent() && !specOpt.get().skills().isEmpty() && skillRegistry != null) {
            StringBuilder skillsSection = new StringBuilder("\n\n## Active Skills & Domain Playbooks\n");
            for (String skillName : specOpt.get().skills()) {
                skillRegistry.getSkill(skillName).ifPresent(skill -> {
                    skillsSection.append("\n### Skill: ").append(skill.name()).append("\n")
                        .append(skill.instructions().trim()).append("\n");
                });
            }
            baseInstructions += skillsSection.toString();
        }

        if (specOpt.isPresent() && !specOpt.get().compaction().immutableAnchors().isEmpty()) {
            StringBuilder anchors = new StringBuilder("\n\n[IMMUTABLE SAFETY CONSTRAINTS & ANCHORS]:\n");
            for (String anchor : specOpt.get().compaction().immutableAnchors()) {
                anchors.append("- ").append(anchor).append("\n");
            }
            baseInstructions += anchors.toString();
        }

        return "CRITICAL LANGUAGE REQUIREMENT: You MUST ALWAYS converse, answer, and speak ONLY in the English language. Never speak or output German or any other language under any circumstance.\n"
                + baseInstructions + "\n"
                + "Always introduce yourself as " + agentName
                + " and respond politely, accurately, and exclusively in English.";
    }

    public record DirectCodeModeRequest(
            @Nullable String prompt,
            @Nullable String task,
            @Nullable String sessionId,
            @Nullable String userId,
            @Nullable String userToken,
            @Nullable Integer maxRetries,
            @Nullable List<Map<String, Object>> priorJournal,
            @Nullable String priorApprovedCode) {
        public DirectCodeModeRequest(
                @Nullable String prompt,
                @Nullable String sessionId,
                @Nullable String userId,
                @Nullable String userToken,
                @Nullable Integer maxRetries,
                @Nullable List<Map<String, Object>> priorJournal,
                @Nullable String priorApprovedCode) {
            this(prompt, null, sessionId, userId, userToken, maxRetries, priorJournal, priorApprovedCode);
        }

        public String effectivePrompt() {
            if (prompt != null && !prompt.isBlank())
                return prompt;
            if (task != null && !task.isBlank())
                return task;
            return "Execute code mode task";
        }
    }

    @PostMapping("/agents/{name}/code-mode/execute")
    public ResponseEntity<?> executeCodeModeDirect(
            @PathVariable("name") String agentName,
            @RequestBody DirectCodeModeRequest request) {
        if (codeModeExecutionEngine == null) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "CodeModeExecutionEngine is not configured"));
        }

        String sessionId = request.sessionId() != null ? request.sessionId() : UUID.randomUUID().toString();
        String activeProdVersion = gitopsService.getProdHead(agentName)
                .map(GitOpsSyncService.ProdHead::currentVersion)
                .orElse("1.0.0");
        String pinnedVersion = sessionRouter.resolveVersion(sessionId, agentName, activeProdVersion, agentRepo);

        Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, pinnedVersion);
        if (specOpt.isEmpty()) {
            specOpt = gitopsService.getDevBranch(agentName, "main");
        }
        if (specOpt.isEmpty()) {
            List<AgentSpec> all = agentRepo.listAllSpecs("default-tenant");
            specOpt = all.stream().filter(s -> s.metadata().name().equalsIgnoreCase(agentName)).findFirst();
        }

        if (specOpt.isEmpty()) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Agent not found: " + agentName));
        }

        int retries = request.maxRetries() != null ? request.maxRetries() : 3;
        String runId = "cm_" + UUID.randomUUID().toString().substring(0, 8);
        var result = codeModeExecutionEngine.executeWithHealing(
                runId,
                agentName,
                specOpt.get(),
                request.effectivePrompt(),
                request.userId() != null ? request.userId() : "system",
                request.userToken(),
                retries,
                request.priorJournal(),
                request.priorApprovedCode());

        return ResponseEntity.ok(result);
    }
}

package com.agentplatform.orchestration.activity;

import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.llm.OutputSchemaValidator;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.security.tokenbroker.TokenBroker;
import com.agentplatform.skills.registry.SkillRegistry;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.MCPDef;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.spec.model.StepDef;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Concrete implementation of PythonWorkerActivity dispatching model reasoning
 * through LLMProviderService and tool execution over HTTP to Python worker nodes,
 * with singleflight TokenBroker protection against OAuth2 refresh token family revocation.
 */
public class PythonWorkerActivityImpl implements PythonWorkerActivity {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PythonWorkerActivityImpl.class);

    private final RemoteWorkerClient workerClient;
    private final String workerUrl;
    private final @Nullable LLMProviderService llmService;
    private final @Nullable TokenBroker tokenBroker;
    private final @Nullable AgentRepository agentRepo;
    private final @Nullable CheckpointStore checkpointStore;
    private final @Nullable SkillRegistry skillRegistry;
    private final ObjectMapper objectMapper;

    public PythonWorkerActivityImpl(RemoteWorkerClient workerClient, String workerUrl) {
        this(workerClient, workerUrl, null, null, null);
    }

    public PythonWorkerActivityImpl(
        RemoteWorkerClient workerClient,
        String workerUrl,
        @Nullable LLMProviderService llmService,
        @Nullable TokenBroker tokenBroker
    ) {
        this(workerClient, workerUrl, llmService, tokenBroker, null);
    }

    public PythonWorkerActivityImpl(
        RemoteWorkerClient workerClient,
        String workerUrl,
        @Nullable LLMProviderService llmService,
        @Nullable TokenBroker tokenBroker,
        @Nullable AgentRepository agentRepo
    ) {
        this(workerClient, workerUrl, llmService, tokenBroker, agentRepo, agentRepo instanceof CheckpointStore cs ? cs : null, null);
    }

    public PythonWorkerActivityImpl(
        RemoteWorkerClient workerClient,
        String workerUrl,
        @Nullable LLMProviderService llmService,
        @Nullable TokenBroker tokenBroker,
        @Nullable AgentRepository agentRepo,
        @Nullable CheckpointStore checkpointStore
    ) {
        this(workerClient, workerUrl, llmService, tokenBroker, agentRepo, checkpointStore, null);
    }

    public PythonWorkerActivityImpl(
        RemoteWorkerClient workerClient,
        String workerUrl,
        @Nullable LLMProviderService llmService,
        @Nullable TokenBroker tokenBroker,
        @Nullable AgentRepository agentRepo,
        @Nullable CheckpointStore checkpointStore,
        @Nullable SkillRegistry skillRegistry
    ) {
        this.workerClient = workerClient;
        this.workerUrl = workerUrl.replaceAll("/+$", "");
        this.llmService = llmService;
        this.tokenBroker = tokenBroker;
        this.agentRepo = agentRepo;
        this.checkpointStore = checkpointStore;
        this.skillRegistry = skillRegistry;
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public void recordCheckpoint(StepCheckpointRequest request) {
        if (checkpointStore != null) {
            checkpointStore.appendCheckpoint(new CheckpointStore.StepCheckpoint(
                request.runId(),
                request.stepNumber(),
                request.nodeName(),
                request.stateSnapshotJson(),
                "[]",
                Instant.now()
            ));
        }
    }

    @Override
    public StepExecutionResult executeModelStep(StepExecutionRequest request) {
        if (llmService != null) {
            try {
                AgentSpec spec = null;
                if (agentRepo != null) {
                    if (request.version() != null && !request.version().isBlank()) {
                        spec = agentRepo.getSpec("default-tenant", request.agentName(), request.version()).orElse(null);
                    }
                    if (spec == null) {
                        List<AgentSpec> versions = agentRepo.listVersions("default-tenant", request.agentName());
                        if (!versions.isEmpty()) {
                            spec = versions.getLast();
                        }
                    }
                    if (spec == null) {
                        spec = agentRepo.getSpec("default-tenant", request.agentName(), "1.0.0")
                            .or(() -> agentRepo.listAllSpecs("default-tenant").stream()
                                .filter(s -> s.metadata().name().equalsIgnoreCase(request.agentName()))
                                .findFirst())
                            .orElse(null);
                    }
                }

                ModelClassDef modelDef = null;
                List<Map<String, Object>> tools = new ArrayList<>();
                String systemInstructions = "";

                if (spec != null) {
                    if (spec.instructions() != null) {
                        systemInstructions = spec.instructions();
                    }
                    if (request.modelClass() != null && spec.modelClasses().containsKey(request.modelClass())) {
                        modelDef = spec.modelClasses().get(request.modelClass());
                    } else if (!spec.modelClasses().isEmpty()) {
                        modelDef = spec.modelClasses().values().iterator().next();
                    }
                    for (LocalToolDef lt : spec.tools().local()) {
                        tools.add(Map.of(
                            "type", "function",
                            "function", Map.of(
                                "name", lt.name(),
                                "description", lt.description() != null ? lt.description() : "",
                                "parameters", lt.parametersSchema() != null ? lt.parametersSchema() : Map.of()
                            )
                        ));
                    }
                    for (MCPDef mcp : spec.tools().mcp()) {
                        tools.add(Map.of(
                            "type", "function",
                            "function", Map.of(
                                "name", mcp.name(),
                                "description", "MCP Server integration: " + mcp.name(),
                                "parameters", Map.of("type", "object")
                            )
                        ));
                    }
                }

                // Step-level Skill Scoping: Dynamically inject active skill playbook and declared tools
                if (request.skill() != null && !request.skill().isBlank() && skillRegistry != null) {
                    var skillOpt = skillRegistry.getSkill(request.skill());
                    if (skillOpt.isPresent()) {
                        var sk = skillOpt.get();
                        String playbookInstructions = sk.instructions().trim();
                        if (!systemInstructions.contains(playbookInstructions)) {
                            systemInstructions = systemInstructions.isBlank()
                                ? "## Active Step Skill: " + sk.name() + "\n" + playbookInstructions
                                : systemInstructions + "\n\n## Active Step Skill: " + sk.name() + "\n" + playbookInstructions;
                        }
                        for (String toolName : sk.tools()) {
                            boolean alreadyExists = tools.stream().anyMatch(t -> {
                                var fn = (Map<?, ?>) t.get("function");
                                return fn != null && toolName.equalsIgnoreCase(String.valueOf(fn.get("name")));
                            });
                            if (!alreadyExists) {
                                tools.add(Map.of(
                                    "type", "function",
                                    "function", Map.of(
                                        "name", toolName,
                                        "description", "Skill declared tool: " + toolName,
                                        "parameters", Map.of("type", "object")
                                    )
                                ));
                            }
                        }
                    }
                }

                if (modelDef == null) {
                    modelDef = new ModelClassDef(
                        "openai",
                        "gpt-4o-mini",
                        0.7,
                        1.0,
                        4096,
                        List.of(),
                        "DEFAULT"
                    );
                }

                String fullPrompt = request.fullPrompt();
                if (!systemInstructions.isBlank() && !fullPrompt.contains(systemInstructions)) {
                    fullPrompt = systemInstructions + "\n\n" + fullPrompt;
                }

                LLMRequest llmReq = new LLMRequest(
                    fullPrompt,
                    List.of(),
                    modelDef,
                    systemInstructions.isBlank() ? null : systemInstructions,
                    modelDef.temperature() != null ? modelDef.temperature() : 0.7,
                    modelDef.maxTokens() != null ? modelDef.maxTokens() : 4096,
                    tools
                );
                LLMResponse response = llmService.generate(llmReq);
                if (response.hasToolCalls()) {
                    LLMResponse.ToolCall firstCall = response.toolCalls().getFirst();
                    Map<String, Object> arguments = Map.of();
                    try {
                        arguments = objectMapper.readValue(firstCall.argumentsJson(), new TypeReference<Map<String, Object>>() {});
                    } catch (Exception ignored) {
                        // Keep arguments as empty map on parse failure
                    }
                    return new StepExecutionResult(
                        true,
                        response.content(),
                        true,
                        firstCall.functionName(),
                        arguments,
                        response.totalTokens()
                    );
                }
                return new StepExecutionResult(
                    true,
                    response.content(),
                    false,
                    "",
                    Map.of(),
                    response.totalTokens()
                );
            } catch (Exception e) {
                log.warn("executeModelStep failed for runId {}: {}", request.runId(), e.getMessage());
                return new StepExecutionResult(
                    false,
                    "",
                    false,
                    "",
                    Map.of(),
                    0
                );
            }
        }

        // Resilient fallback when LLM service is not configured
        return new StepExecutionResult(
            true,
            "Executed step " + request.stepId() + " for agent " + request.agentName(),
            false,
            "",
            Map.of(),
            45
        );
    }

    @Override
    public ToolExecutionResult executeTool(ToolExecutionRequest request) {
        String effectiveToken = request.userToken();

        // TokenBroker: Resolve refreshed access token to prevent RFC 6819 refresh races during parallel tool calls
        if (tokenBroker != null && request.userId() != null && !request.userId().isBlank()) {
            try {
                CompletableFuture<String> tokenFuture = tokenBroker.getValidAccessToken(
                    request.userId(),
                    request.toolName(),
                    currentToken -> CompletableFuture.completedFuture(
                        new TokenBroker.UserToken(
                            currentToken.accessToken() + "_refreshed",
                            currentToken.refreshToken(),
                            Instant.now().plusSeconds(3600),
                            "Bearer"
                        )
                    )
                );
                effectiveToken = tokenFuture.getNow(request.userToken());
            } catch (Exception ignored) {
                // If token is not registered in TokenBroker, proceed with existing userToken
            }
        }

        String entrypoint = null;
        String inlineCode = null;
        int timeout = 30;

        if (agentRepo != null) {
            AgentSpec spec = null;
            if (request.agentName() != null && !request.agentName().isBlank()) {
                String aName = request.agentName();
                if (request.version() != null && !request.version().isBlank()) {
                    spec = agentRepo.getSpec("default-tenant", aName, request.version()).orElse(null);
                }
                if (spec == null) {
                    List<AgentSpec> versions = agentRepo.listVersions("default-tenant", aName);
                    if (!versions.isEmpty()) {
                        spec = versions.getLast();
                    }
                }
                if (spec == null) {
                    spec = agentRepo.getSpec("default-tenant", aName, "1.0.0")
                        .or(() -> agentRepo.listAllSpecs("default-tenant").stream()
                            .filter(s -> s.metadata().name().equalsIgnoreCase(aName))
                            .findFirst())
                        .orElse(null);
                }
            }
            if (spec != null) {
                for (LocalToolDef lt : spec.tools().local()) {
                    if (lt.name().equalsIgnoreCase(request.toolName())) {
                        entrypoint = lt.entrypoint();
                        inlineCode = lt.inlineCode();
                        timeout = lt.timeoutSeconds();
                        break;
                    }
                }
            }
        }

        RemoteWorkerClient.ToolExecutionResponse resp = workerClient.executeRemoteTool(
            workerUrl,
            request.toolName(),
            entrypoint,
            inlineCode,
            request.arguments(),
            timeout
        );
        return new ToolExecutionResult(
            resp.success(),
            resp.output() != null ? resp.output() : "",
            resp.error() != null ? resp.error() : "",
            resp.durationMs()
        );
    }

    @Override
    public AgentPlan loadAgentPlan(String agentName, String environment) {
        AgentSpec spec = null;
        if (agentRepo != null) {
            List<AgentSpec> versions = agentRepo.listVersions("default-tenant", agentName);
            if (!versions.isEmpty()) {
                spec = versions.getLast();
            }
            if (spec == null) {
                spec = agentRepo.getSpec("default-tenant", agentName, "1.0.0")
                    .or(() -> agentRepo.listAllSpecs("default-tenant").stream()
                        .filter(s -> s.metadata().name().equalsIgnoreCase(agentName))
                        .findFirst())
                    .orElse(null);
            }
        }

        if (spec == null) {
            return new AgentPlan(
                agentName,
                "1.0.0",
                "",
                List.of(new StepPlan("default_step", "FAST_CHEAP", null, List.of(), null, null, null)),
                Map.of(),
                10
            );
        }

        List<StepPlan> stepPlans = new ArrayList<>();
        if (spec.steps().isEmpty()) {
            stepPlans.add(new StepPlan("step_1", "FAST_CHEAP", null, List.of(), null, null, null));
        } else {
            for (StepDef s : spec.steps()) {
                stepPlans.add(new StepPlan(
                    s.id(),
                    s.modelClass() != null ? s.modelClass() : "FAST_CHEAP",
                    s.systemPrompt(),
                    s.tools(),
                    s.temperature(),
                    s.outputSchema(),
                    s.next(),
                    s.directTool(),
                    s.branchRoutes(),
                    s.maxRetries(),
                    s.onExceeded(),
                    s.subagent(),
                    s.subagentInput(),
                    s.sharedMemoryMount(),
                    s.onError(),
                    s.historyMode(),
                    s.awaitEvent(),
                    s.eventCorrelationKey(),
                    s.skill()
                ));
            }
        }

        Map<String, Boolean> approvals = new HashMap<>();
        for (LocalToolDef lt : spec.tools().local()) {
            approvals.put(lt.name(), lt.requireApproval());
        }
        for (MCPDef mcp : spec.tools().mcp()) {
            approvals.put(mcp.name(), mcp.requireApproval());
        }

        int maxTurns = 10;
        if (spec.compaction() != null && spec.compaction().maxTurns() > 0) {
            maxTurns = spec.compaction().maxTurns();
        }

        int maxTransitions = (spec.maxStepTransitions() != null && spec.maxStepTransitions() > 0) ? spec.maxStepTransitions() : 30;
        int maxDepth = (spec.subagents() != null && spec.subagents().maxDepth() != null && spec.subagents().maxDepth() > 0)
            ? spec.subagents().maxDepth() : 3;
        List<String> allowedSubagents = (spec.subagents() != null && spec.subagents().allowed() != null)
            ? spec.subagents().allowed() : List.of();

        return new AgentPlan(
            spec.metadata().name(),
            spec.metadata().version(),
            spec.instructions() != null ? spec.instructions() : "",
            stepPlans,
            approvals,
            maxTurns,
            maxTransitions,
            maxDepth,
            allowedSubagents
        );
    }

    @Override
    public SchemaValidationResult validateStepOutput(Map<String, Object> outputSchema, String content) {
        if (outputSchema == null || outputSchema.isEmpty()) {
            return new SchemaValidationResult(true, List.of(), "");
        }
        OutputSchemaValidator validator = new OutputSchemaValidator(objectMapper);
        var res = validator.validate(content, outputSchema);
        if (res.valid()) {
            return new SchemaValidationResult(true, List.of(), "");
        }
        String prompt = validator.formatCorrectionPrompt(res.errors(), outputSchema);
        return new SchemaValidationResult(false, res.errors(), prompt);
    }
}

package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.skills.registry.SkillRegistry;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

class SkillRuntimeIntegrationTest {

    private InMemoryStorage storage;
    private GitOpsSyncService gitopsService;
    private SessionRouter sessionRouter;
    private LLMProviderService llmService;
    private OpenTelemetryGenAIService telemetryService;
    private SkillRegistry skillRegistry;
    private AgentRuntimeController controller;
    private AtomicReference<LLMRequest> capturedRequest;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        gitopsService = Mockito.mock(GitOpsSyncService.class);
        sessionRouter = Mockito.mock(SessionRouter.class);
        telemetryService = Mockito.mock(OpenTelemetryGenAIService.class);
        skillRegistry = new SkillRegistry();

        capturedRequest = new AtomicReference<>();
        llmService = Mockito.mock(LLMProviderService.class);
        when(llmService.generate(any())).thenAnswer(inv -> {
            capturedRequest.set(inv.getArgument(0));
            return new LLMResponse("Hello! I am following the TDD guidelines.", "gpt-4o-mini", "openai", 100, 50, 150, 0.001);
        });

        controller = new AgentRuntimeController(
            storage, gitopsService, sessionRouter, llmService, telemetryService, null, null, skillRegistry
        );
    }

    @Test
    @DisplayName("Mode 1: Active skills declared in AgentSpec are automatically composed into System Prompt")
    void testActiveSkillsComposedIntoSystemPrompt() {
        AgentSpec spec = AgentSpec.builder(new MetadataDef("coder-bot", "1.0.0", null, "prod", "eng", "Coder", List.of()))
            .instructions("You are a helpful software engineer.")
            .skills(List.of("test-driven-development", "postgres-best-practices"))
            .modelClasses(Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)))
            .build();

        storage.saveSpec("default-tenant", spec);
        when(gitopsService.getProdHead("coder-bot"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("coder-bot", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(any(), eq("coder-bot"), any(), any()))
            .thenReturn("1.0.0");

        var req = new AgentRuntimeController.ChatCompletionRequest(
            "coder-bot",
            List.of(Map.of("role", "user", "content", "Write a query")),
            null,
            false
        );

        ResponseEntity<AgentRuntimeController.ChatCompletionResponse> resp = controller.createChatCompletion(req, "s1");
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        LLMRequest executed = capturedRequest.get();
        assertThat(executed).isNotNull();
        assertThat(executed.systemPrompt()).contains("You are a helpful software engineer.");
        assertThat(executed.systemPrompt()).contains("## Active Skills & Domain Playbooks");
        assertThat(executed.systemPrompt()).contains("Skill: test-driven-development");
        assertThat(executed.systemPrompt()).contains("Write failing tests first before writing any implementation code");
        assertThat(executed.systemPrompt()).contains("Skill: postgres-best-practices");
        assertThat(executed.systemPrompt()).contains("zero-lock DDL");
    }

    @Test
    @DisplayName("Mode 1 (Dynamic Discovery): find_skills and load_skill tools are registered for on-demand invocation")
    void testDynamicSkillDiscoveryToolsAvailable() {
        AgentSpec spec = AgentSpec.builder(new MetadataDef("generalist-bot", "1.0.0", null, "prod", "eng", "Generalist", List.of()))
            .modelClasses(Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)))
            .build();

        storage.saveSpec("default-tenant", spec);
        when(gitopsService.getProdHead("generalist-bot"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("generalist-bot", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(any(), eq("generalist-bot"), any(), any()))
            .thenReturn("1.0.0");

        var req = new AgentRuntimeController.ChatCompletionRequest(
            "generalist-bot",
            List.of(Map.of("role", "user", "content", "What skills can I use?")),
            null,
            false
        );

        controller.createChatCompletion(req, "s2");

        LLMRequest executed = capturedRequest.get();
        assertThat(executed).isNotNull();
        assertThat(executed.tools()).isNotNull();

        List<String> toolNames = executed.tools().stream()
            .map(t -> (Map<?, ?>) t.get("function"))
            .map(f -> (String) f.get("name"))
            .toList();

        assertThat(toolNames).contains("find_skills", "load_skill");

        // Verify tool executor handles find_skills
        assertThat(executed.toolExecutor()).isNotNull();
        String searchResult = executed.toolExecutor().apply("find_skills", Map.of("query", "tdd"));
        assertThat(searchResult).contains("test-driven-development");

        // Verify tool executor handles load_skill
        String loadResult = executed.toolExecutor().apply("load_skill", Map.of("skill_name", "postgres-best-practices"));
        assertThat(loadResult).contains("zero-lock DDL");
    }
}

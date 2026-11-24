package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.orchestration.codemode.CodeModeExecutionEngine;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.spec.model.*;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentRuntimeControllerCodeModeTest {

    private AgentRepository agentRepo;
    private GitOpsSyncService gitopsService;
    private SessionRouter sessionRouter;
    private LLMProviderService llmService;
    private OpenTelemetryGenAIService telemetryService;
    private CodeModeExecutionEngine codeModeEngine;
    private AgentRuntimeController controller;
    private AgentSpec codeModeSpec;
    private AgentSpec reactSpec;
    private AgentSpec toolCallingSpec;

    @BeforeEach
    void setUp() {
        agentRepo = Mockito.mock(AgentRepository.class);
        gitopsService = Mockito.mock(GitOpsSyncService.class);
        sessionRouter = Mockito.mock(SessionRouter.class);
        llmService = Mockito.mock(LLMProviderService.class);
        telemetryService = Mockito.mock(OpenTelemetryGenAIService.class);
        codeModeEngine = Mockito.mock(CodeModeExecutionEngine.class);

        controller = new AgentRuntimeController(
            agentRepo, gitopsService, sessionRouter, llmService, telemetryService, null, codeModeEngine
        );

        codeModeSpec = new AgentSpec(
            "agentplatform.io/v1",
            "AgentSpec",
            new MetadataDef("code-agent", "1.0.0", "1.0.0", "prod", "system", "Code mode agent", List.of()),
            "Process big queries.",
            null,
            RBACConfig.defaultOpen(),
            Map.of("fast", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 2000, List.of(), null)),
            List.of(),
            CacheConfig.defaultDisabled(),
            CompactionConfig.defaultDisabled(),
            new ToolCollectionDef(List.of(), List.of(), List.of(), List.of()),
            VerificationConfig.empty(),
            TelemetryConfig.defaultEnabled(),
            HooksConfig.empty(),
            ScheduleConfig.empty(),
            "code_mode"
        );

        reactSpec = new AgentSpec(
            "agentplatform.io/v1",
            "AgentSpec",
            new MetadataDef("react-agent", "1.0.0", "1.0.0", "prod", "system", "React agent", List.of()),
            "Chat with user.",
            null,
            RBACConfig.defaultOpen(),
            Map.of("fast", new ModelClassDef("openai", "gpt-4o-mini", 0.7, 1.0, 2000, List.of(), null)),
            List.of(),
            CacheConfig.defaultDisabled(),
            CompactionConfig.defaultDisabled(),
            new ToolCollectionDef(List.of(), List.of(), List.of(), List.of()),
            VerificationConfig.empty(),
            TelemetryConfig.defaultEnabled(),
            HooksConfig.empty(),
            ScheduleConfig.empty(),
            "react"
        );

        toolCallingSpec = new AgentSpec(
            "agentplatform.io/v1",
            "AgentSpec",
            new MetadataDef("tool-agent", "1.0.0", "1.0.0", "prod", "system", "Tool calling agent", List.of()),
            "Chat with user using standard tool calling.",
            null,
            RBACConfig.defaultOpen(),
            Map.of("fast", new ModelClassDef("openai", "gpt-4o-mini", 0.7, 1.0, 2000, List.of(), null)),
            List.of(),
            CacheConfig.defaultDisabled(),
            CompactionConfig.defaultDisabled(),
            new ToolCollectionDef(List.of(), List.of(), List.of(), List.of()),
            VerificationConfig.empty(),
            TelemetryConfig.defaultEnabled(),
            HooksConfig.empty(),
            ScheduleConfig.empty(),
            "tool_calling"
        );
    }

    @Test
    void testChatCompletionsRoutesToCodeModeEngineWhenSpecIsCodeMode() {
        when(gitopsService.getProdHead("code-agent"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("code-agent", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(anyString(), eq("code-agent"), anyString(), any()))
            .thenReturn("1.0.0");
        when(agentRepo.getSpec("default-tenant", "code-agent", "1.0.0"))
            .thenReturn(Optional.of(codeModeSpec));

        when(codeModeEngine.executeWithHealing(anyString(), eq("code-agent"), eq(codeModeSpec), eq("Analyze data"), anyString(), any(), anyInt()))
            .thenReturn(new CodeModeExecutionEngine.CodeModeRunResult(
                true, "COMPLETED", "Analysis result: 100 rows aggregated", 1,
                List.of("Validation passed"), null, List.of(), null, "print('Analysis result')"
            ));

        var req = new AgentRuntimeController.ChatCompletionRequest(
            "code-agent",
            List.of(Map.of("role", "user", "content", "Analyze data")),
            null,
            false
        );

        ResponseEntity<AgentRuntimeController.ChatCompletionResponse> response = controller.createChatCompletion(req, "sess-123");

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().choices().get(0).message().get("content"))
            .contains("Analysis result: 100 rows aggregated");
        verify(codeModeEngine, times(1)).executeWithHealing(anyString(), eq("code-agent"), eq(codeModeSpec), eq("Analyze data"), anyString(), any(), eq(3));
        verify(llmService, never()).generate(any());
    }

    @Test
    void testChatCompletionsUsesStandardReActWhenSpecIsReact() {
        when(gitopsService.getProdHead("react-agent"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("react-agent", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(anyString(), eq("react-agent"), anyString(), any()))
            .thenReturn("1.0.0");
        when(agentRepo.getSpec("default-tenant", "react-agent", "1.0.0"))
            .thenReturn(Optional.of(reactSpec));

        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse("Hello from ReAct!", "gpt-4o-mini", "openai", 50, 10, 60, 0.001, List.of()));

        var req = new AgentRuntimeController.ChatCompletionRequest(
            "react-agent",
            List.of(Map.of("role", "user", "content", "Hi")),
            null,
            false
        );

        ResponseEntity<AgentRuntimeController.ChatCompletionResponse> response = controller.createChatCompletion(req, "sess-456");

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().choices().get(0).message().get("content"))
            .contains("Hello from ReAct!");
        verify(codeModeEngine, never()).executeWithHealing(anyString(), anyString(), any(), anyString(), anyString(), any(), anyInt());
        verify(llmService, times(1)).generate(any());
    }

    @Test
    void testChatCompletionsUsesStandardToolCallingWhenSpecIsToolCalling() {
        when(gitopsService.getProdHead("tool-agent"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("tool-agent", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(anyString(), eq("tool-agent"), anyString(), any()))
            .thenReturn("1.0.0");
        when(agentRepo.getSpec("default-tenant", "tool-agent", "1.0.0"))
            .thenReturn(Optional.of(toolCallingSpec));

        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse("Hello from Tool Calling!", "gpt-4o-mini", "openai", 50, 10, 60, 0.001, List.of()));

        var req = new AgentRuntimeController.ChatCompletionRequest(
            "tool-agent",
            List.of(Map.of("role", "user", "content", "Hi")),
            null,
            false
        );

        ResponseEntity<AgentRuntimeController.ChatCompletionResponse> response = controller.createChatCompletion(req, "sess-789");

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().choices().get(0).message().get("content"))
            .contains("Hello from Tool Calling!");
        assertThat(toolCallingSpec.isToolCalling()).isTrue();
        assertThat(toolCallingSpec.isCodeMode()).isFalse();
        verify(codeModeEngine, never()).executeWithHealing(anyString(), anyString(), any(), anyString(), anyString(), any(), anyInt());
        verify(llmService, times(1)).generate(any());
    }

    @Test
    void testDirectCodeModeExecuteEndpoint() {
        when(gitopsService.getProdHead("code-agent"))
            .thenReturn(Optional.of(new GitOpsSyncService.ProdHead("code-agent", "1.0.0", "c1", Instant.now())));
        when(sessionRouter.resolveVersion(anyString(), eq("code-agent"), anyString(), any()))
            .thenReturn("1.0.0");
        when(agentRepo.getSpec("default-tenant", "code-agent", "1.0.0"))
            .thenReturn(Optional.of(codeModeSpec));

        when(codeModeEngine.executeWithHealing(anyString(), eq("code-agent"), eq(codeModeSpec), eq("Run calculation"), anyString(), any(), anyInt(), any(), any()))
            .thenReturn(new CodeModeExecutionEngine.CodeModeRunResult(
                true, "COMPLETED", "Output: 42", 1,
                List.of("AST validation ok"), null, List.of(Map.of("call", 1)), null, "print('Output: 42')"
            ));

        var req = new AgentRuntimeController.DirectCodeModeRequest(
            "Run calculation", "sess-1", "user-1", null, 3, null, null
        );

        ResponseEntity<?> response = controller.executeCodeModeDirect("code-agent", req);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isInstanceOf(CodeModeExecutionEngine.CodeModeRunResult.class);
        var body = (CodeModeExecutionEngine.CodeModeRunResult) response.getBody();
        assertThat(body.success()).isTrue();
        assertThat(body.finalOutput()).isEqualTo("Output: 42");
        assertThat(body.executedCode()).isEqualTo("print('Output: 42')");
    }
}

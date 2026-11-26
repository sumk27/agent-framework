package com.agentplatform.orchestration.activity;

import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.security.tokenbroker.TokenBroker;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class PythonWorkerActivityImplTest {

    @Test
    @DisplayName("executeModelStep invokes LLMProviderService and extracts function call parameters")
    void testExecuteModelStepWithLLM() {
        LLMProviderService mockLLM = new LLMProviderService() {
            @Override
            public LLMResponse generate(LLMRequest request) {
                return new LLMResponse(
                    "I will check the order status.",
                    "gpt-4o-mini",
                    "openai",
                    15,
                    20,
                    120L,
                    0.0001,
                    List.of(new LLMResponse.ToolCall("call_1", "lookup_order", "{\"orderId\":\"ord_123\"}"))
                );
            }

            @Override
            public void stream(LLMRequest request, java.util.function.Consumer<String> onToken, Runnable onComplete, java.util.function.Consumer<Throwable> onError) {
                onComplete.run();
            }
        };

        RemoteWorkerClient mockWorkerClient = new RemoteWorkerClient();
        PythonWorkerActivityImpl activity = new PythonWorkerActivityImpl(mockWorkerClient, "http://localhost:8000", mockLLM, null);

        PythonWorkerActivity.StepExecutionRequest req = new PythonWorkerActivity.StepExecutionRequest(
            "run-101", "support-agent", "step-1", "FAST_CHEAP", "Find status for ord_123", "tok-abc"
        );

        PythonWorkerActivity.StepExecutionResult res = activity.executeModelStep(req);
        assertThat(res.isSuccess()).isTrue();
        assertThat(res.requiresToolCall()).isTrue();
        assertThat(res.requestedToolName()).isEqualTo("lookup_order");
        assertThat(res.toolArguments()).containsEntry("orderId", "ord_123");
        assertThat(res.tokensUsed()).isEqualTo(35);
    }

    @Test
    @DisplayName("executeTool leverages TokenBroker to preemptively refresh token before remote dispatch")
    void testExecuteToolWithTokenBroker() {
        TokenBroker broker = new TokenBroker();
        // Register token that is nearing expiration
        broker.registerToken("user_alice", "payment_mcp", "expired_tok", "refresh_tok_secret", Instant.now().minusSeconds(10));

        AtomicBoolean remoteExecuted = new AtomicBoolean(false);
        RemoteWorkerClient mockWorkerClient = new RemoteWorkerClient() {
            @Override
            public ToolExecutionResponse executeRemoteTool(
                String workerBaseUrl,
                String name,
                @Nullable String entrypoint,
                @Nullable String inlineCode,
                Map<String, Object> arguments,
                int timeoutSeconds
            ) {
                remoteExecuted.set(true);
                return new ToolExecutionResponse(true, "{\"charge\":\"success\"}", null, 55L);
            }
        };

        PythonWorkerActivityImpl activity = new PythonWorkerActivityImpl(mockWorkerClient, "http://localhost:8000", null, broker);

        PythonWorkerActivity.ToolExecutionRequest toolReq = new PythonWorkerActivity.ToolExecutionRequest(
            "run-pay-1", "payment_mcp", Map.of("amount", 50), "user_alice", "expired_tok"
        );

        PythonWorkerActivity.ToolExecutionResult result = activity.executeTool(toolReq);
        assertThat(result.success()).isTrue();
        assertThat(remoteExecuted.get()).isTrue();
        assertThat(result.output().toString()).contains("charge");
    }

    @Test
    @DisplayName("executeModelStep dynamically retrieves AgentSpec from repository with resolved model classes & tools")
    void testExecuteModelStepWithAgentRepoResolution() {
        com.agentplatform.repository.InMemoryStorage storage = new com.agentplatform.repository.InMemoryStorage();
        com.agentplatform.spec.model.ModelClassDef customModel = new com.agentplatform.spec.model.ModelClassDef(
            "anthropic", "claude-3-7-sonnet", 0.2, 1.0, 8192, List.of(), "DEFAULT", null, null
        );
        com.agentplatform.spec.model.LocalToolDef customTool = new com.agentplatform.spec.model.LocalToolDef(
            "calc_vat", "tools.py:calc_vat", null, "Calculates VAT", Map.of(), false, 30, null
        );
        com.agentplatform.spec.model.AgentSpec spec = com.agentplatform.spec.model.AgentSpec.builder(
            new com.agentplatform.spec.model.MetadataDef(
                "finance-agent", "1.0.0", null, "prod", "finance-team", "Finance Bot", List.of()
            ))
            .instructions("Always follow GAAP accounting standards.")
            .inputSchema(Map.of())
            .rbac(com.agentplatform.spec.model.RBACConfig.defaultOpen())
            .modelClasses(Map.of("REASONING_HEAVY", customModel))
            .tools(new com.agentplatform.spec.model.ToolCollectionDef(List.of(customTool), List.of(), List.of(), List.of()))
            .build();
        storage.saveSpec("default-tenant", spec);

        java.util.concurrent.atomic.AtomicReference<LLMRequest> capturedRequest = new java.util.concurrent.atomic.AtomicReference<>();
        LLMProviderService mockLLM = new LLMProviderService() {
            @Override
            public LLMResponse generate(LLMRequest request) {
                capturedRequest.set(request);
                return new LLMResponse(
                    "VAT calculation prepared.", "claude-3-7-sonnet", "anthropic", 20, 30, 150L, 0.0005, List.of()
                );
            }

            @Override
            public void stream(LLMRequest request, java.util.function.Consumer<String> onToken, Runnable onComplete, java.util.function.Consumer<Throwable> onError) {
                onComplete.run();
            }
        };

        RemoteWorkerClient mockWorkerClient = new RemoteWorkerClient();
        PythonWorkerActivityImpl activity = new PythonWorkerActivityImpl(
            mockWorkerClient, "http://localhost:8000", mockLLM, null, storage
        );

        PythonWorkerActivity.StepExecutionRequest req = new PythonWorkerActivity.StepExecutionRequest(
            "run-fin-1", "finance-agent", "step-1", "REASONING_HEAVY", "Calculate VAT for invoice #44", "tok-xyz"
        );

        PythonWorkerActivity.StepExecutionResult res = activity.executeModelStep(req);
        assertThat(res.isSuccess()).isTrue();
        assertThat(capturedRequest.get()).isNotNull();
        assertThat(capturedRequest.get().modelClass().modelName()).isEqualTo("claude-3-7-sonnet");
        assertThat(capturedRequest.get().modelClass().provider()).isEqualTo("anthropic");
        assertThat(capturedRequest.get().prompt()).contains("Always follow GAAP accounting standards.");
        assertThat(capturedRequest.get().tools()).hasSize(1);
    }

    @Test
    @DisplayName("executeTool scopes strictly to requested agentName and avoids cross-agent tool contamination")
    void testExecuteToolScopedStrictlyToAgentName() {
        com.agentplatform.repository.InMemoryStorage storage = new com.agentplatform.repository.InMemoryStorage();

        // Agent A has a tool "shared_tool" with custom inline code A
        com.agentplatform.spec.model.LocalToolDef toolA = new com.agentplatform.spec.model.LocalToolDef(
            "shared_tool", "agent_a.py:run", "def run(): return 'A'", "Tool A", Map.of(), false, 15, null
        );
        com.agentplatform.spec.model.AgentSpec specA = com.agentplatform.spec.model.AgentSpec.builder(
            new com.agentplatform.spec.model.MetadataDef("agent-a", "1.0.0", null, "prod", "team-a", "Agent A", List.of())
        ).tools(new com.agentplatform.spec.model.ToolCollectionDef(List.of(toolA), List.of(), List.of(), List.of())).build();

        // Agent B has a tool "shared_tool" with custom inline code B
        com.agentplatform.spec.model.LocalToolDef toolB = new com.agentplatform.spec.model.LocalToolDef(
            "shared_tool", "agent_b.py:run", "def run(): return 'B'", "Tool B", Map.of(), false, 45, null
        );
        com.agentplatform.spec.model.AgentSpec specB = com.agentplatform.spec.model.AgentSpec.builder(
            new com.agentplatform.spec.model.MetadataDef("agent-b", "1.0.0", null, "prod", "team-b", "Agent B", List.of())
        ).tools(new com.agentplatform.spec.model.ToolCollectionDef(List.of(toolB), List.of(), List.of(), List.of())).build();

        storage.saveSpec("default-tenant", specA);
        storage.saveSpec("default-tenant", specB);

        java.util.concurrent.atomic.AtomicReference<String> executedEntrypoint = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger executedTimeout = new java.util.concurrent.atomic.AtomicInteger();

        RemoteWorkerClient mockWorkerClient = new RemoteWorkerClient() {
            @Override
            public ToolExecutionResponse executeRemoteTool(
                String workerBaseUrl,
                String name,
                @org.jspecify.annotations.Nullable String entrypoint,
                @org.jspecify.annotations.Nullable String inlineCode,
                Map<String, Object> arguments,
                int timeoutSeconds
            ) {
                executedEntrypoint.set(entrypoint);
                executedTimeout.set(timeoutSeconds);
                return new ToolExecutionResponse(true, "OK", null, 10L);
            }
        };

        PythonWorkerActivityImpl activity = new PythonWorkerActivityImpl(
            mockWorkerClient, "http://localhost:8000", null, null, storage
        );

        // Execute tool for agent-b specifically
        PythonWorkerActivity.ToolExecutionRequest reqB = new PythonWorkerActivity.ToolExecutionRequest(
            "run-12345", "shared_tool", Map.of(), "user_b", "tok_b", "agent-b"
        );
        PythonWorkerActivity.ToolExecutionResult resB = activity.executeTool(reqB);

        assertThat(resB.success()).isTrue();
        assertThat(executedEntrypoint.get()).isEqualTo("agent_b.py:run");
        assertThat(executedTimeout.get()).isEqualTo(45);
    }

    @Test
    @DisplayName("executeModelStep dynamically injects step-level skill instructions and declared tools")
    void testExecuteModelStepWithStepSkillInjection() {
        com.agentplatform.skills.registry.SkillRegistry registry = new com.agentplatform.skills.registry.SkillRegistry();
        com.agentplatform.skills.model.SkillDef secSkill = com.agentplatform.skills.model.SkillDef.builder("owasp-defense")
            .description("OWASP input sanitization playbook")
            .instructions("Always sanitize inputs against SQL injection and command traversal.")
            .tools(List.of("sql_sanitizer", "path_validator"))
            .version("1.0.0")
            .build();
        registry.registerSkill(secSkill);

        java.util.concurrent.atomic.AtomicReference<com.agentplatform.llm.LLMRequest> capturedReq = new java.util.concurrent.atomic.AtomicReference<>();
        com.agentplatform.llm.LLMProviderService mockLLM = new com.agentplatform.llm.LLMProviderService() {
            @Override
            public com.agentplatform.llm.LLMResponse generate(com.agentplatform.llm.LLMRequest req) {
                capturedReq.set(req);
                return new com.agentplatform.llm.LLMResponse("Sanitized inputs", "gpt-4o-mini", "openai", 20, 10, 50L, 0.0001, List.of());
            }

            @Override
            public void stream(com.agentplatform.llm.LLMRequest request, java.util.function.Consumer<String> onToken, Runnable onComplete, java.util.function.Consumer<Throwable> onError) {
                onComplete.run();
            }
        };

        RemoteWorkerClient mockWorkerClient = new RemoteWorkerClient();
        PythonWorkerActivityImpl activity = new PythonWorkerActivityImpl(
            mockWorkerClient, "http://localhost:8000", mockLLM, null, null, null, registry
        );

        PythonWorkerActivity.StepExecutionRequest req = new PythonWorkerActivity.StepExecutionRequest(
            "run-sec-1", "general-agent", "step-input-check", "DEFAULT",
            "Process user login payload", "tok-123", "owasp-defense"
        );

        PythonWorkerActivity.StepExecutionResult res = activity.executeModelStep(req);
        assertThat(res.isSuccess()).isTrue();
        assertThat(capturedReq.get()).isNotNull();
        assertThat(capturedReq.get().systemPrompt()).contains("## Active Step Skill: owasp-defense");
        assertThat(capturedReq.get().systemPrompt()).contains("Always sanitize inputs against SQL injection");
        // Verify declared tools from skill were mounted into LLM request
        List<String> toolNames = capturedReq.get().tools().stream()
            .map(t -> (Map<?, ?>) t.get("function"))
            .map(fn -> String.valueOf(fn.get("name")))
            .toList();
        assertThat(toolNames).contains("sql_sanitizer", "path_validator");
    }
}

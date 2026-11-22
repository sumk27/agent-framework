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
        com.agentplatform.spec.model.AgentSpec spec = new com.agentplatform.spec.model.AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new com.agentplatform.spec.model.MetadataDef(
                "finance-agent", "1.0.0", null, "prod", "finance-team", "Finance Bot", List.of()
            ),
            "Always follow GAAP accounting standards.",
            Map.of(),
            com.agentplatform.spec.model.RBACConfig.defaultOpen(),
            Map.of("REASONING_HEAVY", customModel),
            List.of(),
            com.agentplatform.spec.model.CacheConfig.defaultDisabled(),
            com.agentplatform.spec.model.CompactionConfig.defaultDisabled(),
            new com.agentplatform.spec.model.ToolCollectionDef(List.of(customTool), List.of(), List.of(), List.of()),
            com.agentplatform.spec.model.VerificationConfig.empty(),
            com.agentplatform.spec.model.TelemetryConfig.defaultEnabled(),
            com.agentplatform.spec.model.HooksConfig.empty(),
            com.agentplatform.spec.model.ScheduleConfig.empty()
        );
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
}

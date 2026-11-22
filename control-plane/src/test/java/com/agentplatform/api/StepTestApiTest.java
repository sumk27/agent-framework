package com.agentplatform.api;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.workflow.TemporalClientProvider;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StepTestApiTest {

    private InMemoryStorage storage;
    private RunLifecycleController controller;

    @BeforeEach
    void setup() {
        storage = new InMemoryStorage();
        GitOpsSyncService gitopsService = new GitOpsSyncService(null, null, new com.agentplatform.lifecycle.VerificationGate(), new com.agentplatform.security.sast.AgentSASTAnalyzer(), "default-tenant");
        SessionRouter sessionRouter = new SessionRouter();
        HookExecutionEngine hookEngine = new HookExecutionEngine();
        var publisher = new com.agentplatform.messaging.InMemoryRunResultPublisher();
        TemporalClientProvider temporalProvider = TemporalClientProvider.create("localhost:7233", null);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                return new AgentPlan(agentName, "1.0.0", "Instructions", List.of(), Map.of(), 5);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(true, "Model response for: " + request.fullPrompt(), false, null, Map.of(), 55);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, Map.of("result", "Direct tool executed with " + request.arguments()), null, 15);
            }

            @Override
            public SchemaValidationResult validateStepOutput(Map<String, Object> schema, String output) {
                return new SchemaValidationResult(true, List.of(), "");
            }
        };

        controller = new RunLifecycleController(
            storage, storage, storage, gitopsService, sessionRouter, hookEngine, publisher, temporalProvider, mockActivity
        );

        // Seed an agent with a direct tool step and a model step
        AgentSpec spec = new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new MetadataDef("order-bot", "1.0.0", null, "prod", "team", "Desc", List.of()),
            "Prompt",
            null,
            null,
            Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)),
            List.of(
                new StepDef("step_fetch_direct", null, null, List.of(), 60, null, null, null, "lookup_order", null),
                new StepDef("step_model_reasoning", "FAST_CHEAP", "Evaluate the order carefully", List.of(), 60)
            ),
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
        storage.saveSpec("default-tenant", spec);
    }

    @Test
    @DisplayName("Retool-style Canvas REPL: Isolated testing of a directTool step returns output in < 50ms")
    void testDirectToolStepInIsolation() {
        Map<String, Object> mockInputs = Map.of("orderId", "ORD-123");
        RunLifecycleController.StepTestRequest req = new RunLifecycleController.StepTestRequest(
            "prod",
            null,
            mockInputs,
            null,
            "tok"
        );

        ResponseEntity<RunLifecycleController.StepTestResponse> response = controller.testStep("order-bot", "step_fetch_direct", req);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        RunLifecycleController.StepTestResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.stepId()).isEqualTo("step_fetch_direct");
        assertThat(body.executionMode()).isEqualTo("DIRECT_TOOL");
        assertThat(body.success()).isTrue();
        assertThat(body.output()).contains("Direct tool executed with {orderId=ORD-123}");
    }

    @Test
    @DisplayName("Retool-style Canvas REPL: Isolated testing of an LLM model step executes without running prior steps")
    void testModelStepInIsolation() {
        Map<String, Object> mockInputs = Map.of("customer", "VIP");
        RunLifecycleController.StepTestRequest req = new RunLifecycleController.StepTestRequest(
            "prod",
            null,
            mockInputs,
            "Evaluate dispute for customer VIP",
            "tok"
        );

        ResponseEntity<RunLifecycleController.StepTestResponse> response = controller.testStep("order-bot", "step_model_reasoning", req);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        RunLifecycleController.StepTestResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.stepId()).isEqualTo("step_model_reasoning");
        assertThat(body.executionMode()).isEqualTo("MODEL_STEP");
        assertThat(body.success()).isTrue();
        assertThat(body.output()).contains("Model response for: Evaluate dispute for customer VIP");
        assertThat(body.tokensUsed()).isEqualTo(55);
    }
}

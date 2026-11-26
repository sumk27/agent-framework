package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.PreToolHookDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AgentWorkflowTest {

    @Test
    @DisplayName("Multi-turn reasoning loop: Model invokes tool in Turn 1, processes tool observation, and completes in Turn 2")
    void testMultiTurnReasoningLoop() {
        AtomicInteger stepCounter = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                int step = stepCounter.incrementAndGet();
                if (step == 1) {
                    // Turn 1: Model requests tool call
                    return new StepExecutionResult(
                        true,
                        "Calling weather tool",
                        true,
                        "get_weather",
                        Map.of("city", "San Francisco"),
                        25
                    );
                } else {
                    // Turn 2: Model completes final reasoning
                    return new StepExecutionResult(
                        true,
                        "The weather in San Francisco is 68°F and sunny.",
                        false,
                        "",
                        Map.of(),
                        35
                    );
                }
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "{\"temperature\": 68, \"unit\": \"F\", \"condition\": \"Sunny\"}", "", 40L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-test-1", "weather-agent", "What is the weather in SF?", "dev", "user1", "tok1"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("68°F and sunny");
        assertThat(result.totalTokens()).isEqualTo(60); // 25 + 35
        assertThat(stepCounter.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Pre-tool policy denial terminates workflow immediately with error reason")
    void testPreToolHookDenial() {
        HooksConfig hooks = new HooksConfig(
            List.of(PreToolHookDef.deny("delete_records", "Direct record deletion is forbidden")),
            List.of(),
            List.of(),
            List.of(),
            List.of()
        );

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(
                    true,
                    "Attempting record deletion",
                    true,
                    "delete_records",
                    Map.of("table", "users"),
                    20
                );
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), hooks, mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-deny-1", "admin-agent", "delete users", "prod", "user1", "tok1"
        );

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.failureReason()).contains("Direct record deletion is forbidden");
    }

    @Test
    @DisplayName("Human-in-the-Loop (HITL): Workflow suspends on sensitive tool until approval signal is received")
    void testHumanInTheLoopApprovalSuspensionAndResume() {
        AtomicInteger toolCallCount = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            private int turn = 0;

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                turn++;
                if (turn == 1) {
                    return new StepExecutionResult(
                        true, "I need to process refund of $100", true, "process_refund", Map.of("amount", 100), 25
                    );
                } else {
                    return new StepExecutionResult(
                        true, "Refund processed successfully.", false, "", Map.of(), 20
                    );
                }
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                toolCallCount.incrementAndGet();
                return new ToolExecutionResult(true, "{\"refundId\":\"ref_123\",\"status\":\"APPROVED\"}", "", 30L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);

        // Background thread simulating an operator hitting POST /v1/runs/{id}/approve
        new Thread(() -> {
            try {
                Thread.sleep(60);
                workflow.submitHumanApproval("run-hitl-1", true);
            } catch (InterruptedException ignored) {}
        }).start();

        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-hitl-1", "support-agent", "Please refund $100 for order 99", "prod", "user1", "tok1"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("Refund processed successfully");
        assertThat(toolCallCount.get()).isEqualTo(1);
        assertThat(workflow.getCurrentStatus()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("Human-in-the-Loop (HITL): Workflow terminates cleanly as REJECTED when human operator denies execution")
    void testHumanInTheLoopRejection() {
        AtomicInteger toolCallCount = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(
                    true, "Requesting database drop", true, "destroy_database", Map.of("db", "users"), 30
                );
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                toolCallCount.incrementAndGet();
                return new ToolExecutionResult(true, "DROPPED", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);

        // Operator denies the destruction
        new Thread(() -> {
            try {
                Thread.sleep(60);
                workflow.submitHumanApproval("run-hitl-2", false);
            } catch (InterruptedException ignored) {}
        }).start();

        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-hitl-2", "admin-agent", "drop db users", "prod", "admin1", "tok1"
        );

        assertThat(result.status()).isEqualTo("REJECTED");
        assertThat(result.finalOutput()).contains("rejected by human operator");
        assertThat(toolCallCount.get()).isEqualTo(0); // Sensitive tool was NEVER executed!
        assertThat(workflow.getCurrentStatus()).isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("DAG Step Routing: Step 1 (triage) transitions to Step 2 (resolution) based on nextStepId")
    void testMultiStepDagRouting() {
        AtomicInteger step1Executions = new AtomicInteger(0);
        AtomicInteger step2Executions = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = new StepPlan("triage", "FAST_CHEAP", "Classify issue", List.of(), 0.1, null, "resolution");
                StepPlan s2 = new StepPlan("resolution", "REASONING_HEAVY", "Resolve billing issue", List.of(), 0.2, null, null);
                return new AgentPlan(agentName, "1.0.0", "Support persona", List.of(s1, s2), Map.of(), 5);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("triage".equals(request.stepId())) {
                    step1Executions.incrementAndGet();
                    return new StepExecutionResult(true, "Category: BILLING", false, "", Map.of(), 15);
                } else if ("resolution".equals(request.stepId())) {
                    step2Executions.incrementAndGet();
                    return new StepExecutionResult(true, "Billing dispute resolved with credit.", false, "", Map.of(), 30);
                }
                return new StepExecutionResult(false, "", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-dag-1", "support-agent", "Need refund on order 12", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("Billing dispute resolved with credit");
        assertThat(step1Executions.get()).isEqualTo(1);
        assertThat(step2Executions.get()).isEqualTo(1);
        assertThat(result.totalTokens()).isEqualTo(45);
    }

    @Test
    @DisplayName("Output Schema Self-Correction Feedback Loop in Temporal Workflow: Retries with schema diagnostics")
    void testOutputSchemaSelfCorrectionFeedbackLoop() {
        AtomicInteger attempts = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                Map<String, Object> schema = Map.of(
                    "type", "object",
                    "required", List.of("category", "confidence")
                );
                StepPlan s1 = new StepPlan("classify", "FAST_CHEAP", null, List.of(), 0.0, schema, null);
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1), Map.of(), 5);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                int attempt = attempts.incrementAndGet();
                if (attempt == 1) {
                    // Turn 1 produces invalid output missing 'confidence'
                    return new StepExecutionResult(true, "{\"category\": \"BILLING\"}", false, "", Map.of(), 20);
                } else {
                    // Turn 2 self-corrects after feedback
                    return new StepExecutionResult(true, "{\"category\": \"BILLING\", \"confidence\": 0.95}", false, "", Map.of(), 25);
                }
            }

            @Override
            public SchemaValidationResult validateStepOutput(Map<String, Object> outputSchema, String content) {
                if (!content.contains("confidence")) {
                    return new SchemaValidationResult(false, List.of("Missing required property: 'confidence'"), "FIX: provide confidence");
                }
                return new SchemaValidationResult(true, List.of(), "");
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-schema-1", "classifier-agent", "My card was charged twice", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("\"confidence\": 0.95");
        assertThat(attempts.get()).isEqualTo(2); // Attempt 1 failed schema -> Attempt 2 self-corrected!
    }

    @Test
    @DisplayName("Direct Tool/API Step: Executes deterministic tool directly without invoking LLM model")
    void testDirectToolStepZeroLlmCall() {
        AtomicInteger modelCalls = new AtomicInteger(0);
        AtomicInteger toolCalls = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                // Step 1: directTool = lookup_order (NO LLM modelClass required!)
                StepPlan directStep = new StepPlan(
                    "fetch_data",
                    "DIRECT",
                    null,
                    List.of("lookup_order"),
                    null,
                    null,
                    "END",
                    "lookup_order",
                    null
                );
                return new AgentPlan(agentName, "1.0.0", "", List.of(directStep), Map.of(), 5);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                modelCalls.incrementAndGet();
                return new StepExecutionResult(false, "Should not be called", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                toolCalls.incrementAndGet();
                return new ToolExecutionResult(true, "{\"orderId\": \"ORD-777\", \"status\": \"DELIVERED\"}", "", 15L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-direct-1", "direct-agent", "ORD-777", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("ORD-777");
        assertThat(result.finalOutput()).contains("DELIVERED");
        assertThat(modelCalls.get()).isEqualTo(0); // ZERO LLM calls!
        assertThat(toolCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Branching & Fast Close: Output matching branch route immediately terminates workflow without next steps")
    void testDynamicBranchingAndFastClose() {
        AtomicInteger step1Calls = new AtomicInteger(0);
        AtomicInteger step2Calls = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                // Step 1: Branches to END if output contains RESOLVED, else escalates to step_dispute
                StepPlan s1 = new StepPlan(
                    "triage",
                    "FAST_CHEAP",
                    null,
                    List.of(),
                    0.0,
                    null,
                    "step_dispute",
                    null,
                    Map.of("RESOLVED", "END", "ESCALATE", "step_dispute")
                );
                StepPlan s2 = new StepPlan(
                    "step_dispute",
                    "REASONING_HEAVY",
                    null,
                    List.of(),
                    0.0,
                    null,
                    "END"
                );
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1, s2), Map.of(), 5);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("triage".equals(request.stepId())) {
                    step1Calls.incrementAndGet();
                    // Model decides issue is already resolved -> Fast Close!
                    return new StepExecutionResult(true, "{\"status\": \"RESOLVED\", \"message\": \"Package delivered yesterday\"}", false, "", Map.of(), 20);
                } else if ("step_dispute".equals(request.stepId())) {
                    step2Calls.incrementAndGet();
                    return new StepExecutionResult(true, "Escalated to human supervisor", false, "", Map.of(), 30);
                }
                return new StepExecutionResult(false, "", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-fast-close-1", "fast-close-agent", "Where is my item?", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("RESOLVED");
        assertThat(result.finalOutput()).contains("Package delivered yesterday");
        assertThat(step1Calls.get()).isEqualTo(1);
        assertThat(step2Calls.get()).isEqualTo(0); // STEP 2 WAS SKIPPED! FAST CLOSE TO END!
    }

    @Test
    @DisplayName("Guarded Feedback Loop: Step exceeds maxRetries and successfully routes to onExceeded step")
    void testGuardedFeedbackLoopWithOnExceeded() {
        AtomicInteger generatorCalls = new AtomicInteger(0);
        AtomicInteger reviewerCalls = new AtomicInteger(0);
        AtomicInteger escalationCalls = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = new StepPlan("generator", "FAST_CHEAP", null, List.of(), 0.0, null, "reviewer");
                StepPlan s2 = new StepPlan(
                    "reviewer", "FAST_CHEAP", null, List.of(), 0.0, null, "END",
                    null, Map.of("NEEDS_FIX", "generator"), 2, "escalate_to_human"
                );
                StepPlan s3 = new StepPlan("escalate_to_human", "REASONING_HEAVY", null, List.of(), 0.0, null, "END");
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1, s2, s3), Map.of(), 15);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("generator".equals(request.stepId())) {
                    int run = generatorCalls.incrementAndGet();
                    return new StepExecutionResult(true, "Generated code v" + run, false, "", Map.of(), 20);
                } else if ("reviewer".equals(request.stepId())) {
                    reviewerCalls.incrementAndGet();
                    // Reviewer always rejects -> triggers retry loop
                    return new StepExecutionResult(true, "Status: NEEDS_FIX. Syntax issues found.", false, "", Map.of(), 20);
                } else if ("escalate_to_human".equals(request.stepId())) {
                    escalationCalls.incrementAndGet();
                    return new StepExecutionResult(true, "Escalated to human engineer after retries exhausted", false, "", Map.of(), 20);
                }
                return new StepExecutionResult(false, "", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-loop-guard-1", "loop-agent", "Fix the bug", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("Escalated to human engineer after retries exhausted");
        // Initial run + 2 retries = 3 generator calls and 3 reviewer calls
        assertThat(generatorCalls.get()).isEqualTo(3);
        assertThat(reviewerCalls.get()).isEqualTo(3);
        assertThat(escalationCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Guarded Feedback Loop: Step exceeds maxRetries without onExceeded and fails cleanly")
    void testGuardedFeedbackLoopExceededWithoutOnExceededFails() {
        AtomicInteger generatorCalls = new AtomicInteger(0);
        AtomicInteger reviewerCalls = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = new StepPlan("generator", "FAST_CHEAP", null, List.of(), 0.0, null, "reviewer");
                StepPlan s2 = new StepPlan(
                    "reviewer", "FAST_CHEAP", null, List.of(), 0.0, null, "END",
                    null, Map.of("NEEDS_FIX", "generator"), 1, null // maxRetries: 1, no onExceeded!
                );
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1, s2), Map.of(), 15);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("generator".equals(request.stepId())) {
                    generatorCalls.incrementAndGet();
                    return new StepExecutionResult(true, "Generated code", false, "", Map.of(), 20);
                } else if ("reviewer".equals(request.stepId())) {
                    reviewerCalls.incrementAndGet();
                    return new StepExecutionResult(true, "Status: NEEDS_FIX", false, "", Map.of(), 20);
                }
                return new StepExecutionResult(false, "", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-loop-guard-fail", "loop-agent", "Fix the bug", "prod", "u1", "tok"
        );

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.failureReason()).contains("exceeded maxRetries (1) without onExceeded route");
        // Initial run + 1 retry = 2 reviewer calls
        assertThat(reviewerCalls.get()).isEqualTo(2);
    }
}

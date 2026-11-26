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
                StepPlan directStep = StepPlan.directTool("fetch_data", "lookup_order", "END");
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
                StepPlan s1 = StepPlan.builder("triage")
                    .modelClass("FAST_CHEAP")
                    .temperature(0.0)
                    .nextStepId("step_dispute")
                    .branchRoutes(Map.of("RESOLVED", "END", "ESCALATE", "step_dispute"))
                    .build();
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
                StepPlan s2 = StepPlan.builder("reviewer")
                    .modelClass("FAST_CHEAP")
                    .temperature(0.0)
                    .nextStepId("END")
                    .branchRoutes(Map.of("NEEDS_FIX", "generator"))
                    .maxRetries(2)
                    .onExceeded("escalate_to_human")
                    .build();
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
                StepPlan s2 = StepPlan.builder("reviewer")
                    .modelClass("FAST_CHEAP")
                    .temperature(0.0)
                    .nextStepId("END")
                    .branchRoutes(Map.of("NEEDS_FIX", "generator"))
                    .maxRetries(1)
                    .build();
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

    @Test
    @DisplayName("Subagent Child Workflow: Parent successfully spawns subagent, aggregates tokens, and maps output into StateTree")
    void testSubagentChildWorkflowExecution() {
        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                if ("parent-agent".equals(agentName)) {
                    StepPlan s1 = StepPlan.builder("call_sub")
                        .subagent("fraud-subagent")
                        .subagentInput("Investigate account ACC_789")
                        .sharedMemoryMount("case-file/ACC_789")
                        .nextStepId("synthesize")
                        .build();
                    StepPlan s2 = new StepPlan("synthesize", "FAST_CHEAP", "Summarize findings", List.of(), 0.0, null, "END");
                    return new AgentPlan("parent-agent", "1.0.0", "Main orchestrator", List.of(s1, s2), Map.of(), 10, 30, 3, List.of("fraud-subagent"));
                } else if ("fraud-subagent".equals(agentName)) {
                    StepPlan subStep = new StepPlan("investigate", "FAST_CHEAP", "Audit transactions", List.of(), 0.0, null, "END");
                    return new AgentPlan("fraud-subagent", "1.0.0", "Fraud specialist", List.of(subStep), Map.of(), 10, 30, 3, List.of());
                }
                return new AgentPlan(agentName, "1.0.0", "", List.of(), Map.of(), 10);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("fraud-subagent".equals(request.agentName())) {
                    return new StepExecutionResult(
                        true, "{\"fraudRisk\": \"CRITICAL\", \"confidence\": 0.99}", false, "", Map.of(), 45
                    );
                } else if ("parent-agent".equals(request.agentName())) {
                    return new StepExecutionResult(
                        true, "Decision: Account frozen due to critical fraud risk.", false, "", Map.of(), 25
                    );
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
            "run-parent-1", "parent-agent", "Check account ACC_789", "prod", "user1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("Account frozen due to critical fraud risk");
        assertThat(result.totalTokens()).isEqualTo(70); // 45 (child) + 25 (parent)

        Map<String, Object> stateSnapshot = workflow.getStateTreeSnapshot();
        assertThat(stateSnapshot).containsKey("steps");
        Map<?, ?> stepsMap = (Map<?, ?>) stateSnapshot.get("steps");
        Map<?, ?> subStepData = (Map<?, ?>) stepsMap.get("call_sub");
        assertThat(subStepData).isNotNull();
        assertThat(subStepData.get("status")).isEqualTo("COMPLETED");
        assertThat(subStepData.get("executionCount")).isEqualTo(1);
        Map<?, ?> parsedOutput = (Map<?, ?>) subStepData.get("output");
        assertThat(parsedOutput.get("fraudRisk")).isEqualTo("CRITICAL");
    }

    @Test
    @DisplayName("Subagent Depth Limit: Invocations beyond maxSubagentDepth are rejected with depth exceeded error")
    void testSubagentRecursionDepthLimitExceeded() {
        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = StepPlan.builder("recurse")
                    .subagent("child-agent")
                    .subagentInput("Go deeper")
                    .nextStepId("END")
                    .build();
                // Depth ceiling set to 1: only root agent allowed, child cannot invoke further subagents
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1), Map.of(), 10, 30, 1, List.of("child-agent"));
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(true, "OK", false, "", Map.of(), 10);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-depth-1", "root-agent", "Start delegation", "prod", "user1",
            new AgentWorkflow.ExecutionContext(1, List.of("root-agent"), null, "")
        );

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.failureReason()).contains("Subagent depth limit exceeded");
    }

    @Test
    @DisplayName("Subagent Cycle Detection: Agent A -> Agent B -> Agent A cycle is detected and blocked")
    void testSubagentCycleDetection() {
        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = StepPlan.builder("cycle_step")
                    .subagent("agent-a")
                    .subagentInput("Delegate back to A")
                    .nextStepId("END")
                    .build();
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1), Map.of(), 10, 30, 5, List.of("agent-a"));
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(true, "OK", false, "", Map.of(), 10);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-cycle-1", "agent-b", "Call agent A", "prod", "user1",
            new AgentWorkflow.ExecutionContext(1, List.of("agent-a"), null, "")
        );

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.failureReason()).contains("Subagent cycle detected: target 'agent-a' is already in active call stack");
    }

    @Test
    @DisplayName("Subagent RBAC: Invocation of subagent not in allowedSubagents whitelist is rejected")
    void testSubagentAllowedWhitelistRBAC() {
        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = StepPlan.builder("unauthorized_call")
                    .subagent("crypto-payment-agent")
                    .subagentInput("Pay 10 BTC")
                    .nextStepId("END")
                    .build();
                // Only "summarizer" is allowed; crypto-payment-agent is forbidden!
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1), Map.of(), 10, 30, 3, List.of("summarizer"));
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(true, "OK", false, "", Map.of(), 10);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-rbac-1", "support-agent", "Pay client", "prod", "user1", "tok"
        );

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.failureReason()).contains("Subagent invocation denied: target 'crypto-payment-agent' is not permitted in allowedSubagents whitelist");
    }

    @Test
    @DisplayName("Step onError Routing: Step failure transitions to onError step and passes error context to next layer")
    void testStepOnErrorRoutingOnFailure() {
        AtomicInteger fallbackCalls = new AtomicInteger(0);

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = StepPlan.builder("risky_step")
                    .directTool("failing_payment_gateway")
                    .onError("fallback_step")
                    .nextStepId("END")
                    .build();
                StepPlan s2 = new StepPlan("fallback_step", "FAST_CHEAP", "Handle failure", List.of(), 0.0, null, "END");
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1, s2), Map.of(), 10);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                if ("fallback_step".equals(request.stepId())) {
                    fallbackCalls.incrementAndGet();
                    return new StepExecutionResult(true, "Safely routed to fallback step: " + request.fullPrompt(), false, "", Map.of(), 15);
                }
                return new StepExecutionResult(false, "", false, "", Map.of(), 0);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                if ("failing_payment_gateway".equals(request.toolName())) {
                    return new ToolExecutionResult(false, null, "Payment upstream 503 Service Unavailable", 50L);
                }
                return new ToolExecutionResult(true, "OK", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        AgentWorkflow.WorkflowExecutionResult result = workflow.runAgent(
            "run-error-route-1", "payment-agent", "Process payout", "prod", "user1", "tok"
        );

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).contains("Payment upstream 503 Service Unavailable");
        assertThat(fallbackCalls.get()).isEqualTo(1);

        Map<String, Object> snapshot = workflow.getStateTreeSnapshot();
        Map<?, ?> stepsMap = (Map<?, ?>) snapshot.get("steps");
        Map<?, ?> riskyData = (Map<?, ?>) stepsMap.get("risky_step");
        assertThat(riskyData.get("status")).isEqualTo("FAILED");
        assertThat(riskyData.get("error")).isEqualTo("Payment upstream 503 Service Unavailable");
    }

    @Test
    @DisplayName("StateTree Configurable History: Supports latest vs append modes with execution audit iterations")
    void testStateTreeConfigurableHistory() {
        StateTree tree = new StateTree("run-hist-1", "history-agent");

        // Step 1: Default latest mode executed multiple times
        tree.recordStepOutput("refine_step", "Attempt 1 Output", "latest");
        tree.recordStepOutput("refine_step", "Attempt 2 Output", "latest");
        tree.recordStepOutput("refine_step", "{\"version\": 3, \"status\": \"PERFECT\"}", "latest");

        Map<String, Object> snapshot = tree.getSnapshot();
        Map<?, ?> steps = (Map<?, ?>) snapshot.get("steps");
        Map<?, ?> refineData = (Map<?, ?>) steps.get("refine_step");

        assertThat(refineData.get("executionCount")).isEqualTo(3);
        Map<?, ?> latestOutput = (Map<?, ?>) refineData.get("output");
        assertThat(latestOutput.get("version")).isEqualTo(3);
        List<?> iterations = (List<?>) refineData.get("iterations");
        assertThat(iterations).hasSize(3);

        // Step 2: Append mode accumulates all executions
        tree.recordStepOutput("collector_step", "item-1", "append");
        tree.recordStepOutput("collector_step", "item-2", "append");

        snapshot = tree.getSnapshot();
        steps = (Map<?, ?>) snapshot.get("steps");
        Map<?, ?> collectorData = (Map<?, ?>) steps.get("collector_step");
        assertThat(collectorData.get("executionCount")).isEqualTo(2);
        assertThat(collectorData.get("output")).isEqualTo(List.of("item-1", "item-2"));
    }

    @Test
    @DisplayName("Time-Travel Checkpoint & Snapshot: Rehydration and pruning")
    void testStateTreeSnapshotRehydrationAndPruning() {
        StateTree original = new StateTree("run-parent-1", "pipeline-agent", "user-1", "token-abc", null);
        original.recordStepOutput("step_1", "{\"status\": \"OK\", \"count\": 42}", "latest");
        original.recordStepOutput("step_2", "{\"computed\": 999}", "latest");

        Map<String, Object> snapshot = original.getSnapshot();

        // Re-hydrate for forked run
        StateTree forked = StateTree.fromSnapshot(snapshot, "run-fork-100", null);
        assertThat(forked.getContextVariable("runId")).isEqualTo("run-fork-100");
        assertThat(forked.resolveText("Count is {{steps.step_1.output.count}}")).isEqualTo("Count is 42");
        assertThat(forked.resolveText("Computed is {{steps.step_2.output.computed}}")).isEqualTo("Computed is 999");

        // Prune step_2 for RETRY_STEP
        forked.removeStep("step_2");
        Map<String, Object> forkedSnapshot = forked.getSnapshot();
        Map<?, ?> steps = (Map<?, ?>) forkedSnapshot.get("steps");
        assertThat(steps.containsKey("step_1")).isTrue();
        assertThat(steps.containsKey("step_2")).isFalse();
    }

    @Test
    @DisplayName("Time-Travel Replay & Checkpoint Fork: Resumes execution from step_2 with step_1 pre-seeded in StateTree")
    void testAgentWorkflowTimeTravelForkExecution() {
        List<PythonWorkerActivity.StepCheckpointRequest> checkpoints = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> executedSteps = new java.util.concurrent.CopyOnWriteArrayList<>();

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                StepPlan s1 = new StepPlan("step_1", "FAST_CHEAP", null, List.of(), 0.0, null, "step_2");
                StepPlan s2 = new StepPlan("step_2", "FAST_CHEAP", null, List.of(), 0.0, null, "step_3");
                StepPlan s3 = new StepPlan("step_3", "FAST_CHEAP", null, List.of(), 0.0, null, "END");
                return new AgentPlan(agentName, "1.0.0", "", List.of(s1, s2, s3), Map.of(), 10);
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                executedSteps.add(request.stepId());
                if ("step_1".equals(request.stepId())) {
                    return new StepExecutionResult(true, "{\"step1\": \"done\"}", false, "", Map.of(), 10);
                } else if ("step_2".equals(request.stepId())) {
                    return new StepExecutionResult(true, "{\"step2\": \"done\"}", false, "", Map.of(), 15);
                } else {
                    return new StepExecutionResult(true, "Final pipeline complete with step 3", false, "", Map.of(), 20);
                }
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "{}", "", 0L);
            }

            @Override
            public void recordCheckpoint(StepCheckpointRequest request) {
                checkpoints.add(request);
            }
        };

        // 1. Initial run executing step_1, step_2, step_3
        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        var result1 = workflow.runAgent("run-orig-1", "pipeline-agent", "Start pipeline", "dev", "u1", AgentWorkflow.ExecutionContext.root());
        assertThat(result1.status()).isEqualTo("COMPLETED");
        assertThat(executedSteps).containsExactly("step_1", "step_2", "step_3");
        assertThat(checkpoints).hasSize(3);

        // Capture step 1's snapshot
        String step1SnapshotJson = checkpoints.getFirst().stateSnapshotJson();
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Map<String, Object> snapshot;
        try {
            snapshot = mapper.readValue(step1SnapshotJson, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        // 2. Time-Travel Fork: Fork at step_2, seeding step_1 output without re-executing step_1
        executedSteps.clear();
        checkpoints.clear();

        AgentWorkflowImpl forkedWorkflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        var forkContext = AgentWorkflow.ExecutionContext.forked("step_2", snapshot, "run-orig-1", "test-tok");
        var forkResult = forkedWorkflow.runAgent("run-fork-2", "pipeline-agent", "Resuming pipeline", "dev", "u1", forkContext);

        assertThat(forkResult.status()).isEqualTo("COMPLETED");
        // Verify step_1 was completely skipped, step_2 and step_3 executed!
        assertThat(executedSteps).containsExactly("step_2", "step_3");
        assertThat(forkResult.finalOutput()).contains("Final pipeline complete with step 3");
    }

    @Test
    @DisplayName("Workflow propagates step-level skill scoping into StepExecutionRequest")
    void testStepLevelSkillScopingPropagated() {
        java.util.concurrent.atomic.AtomicReference<String> capturedSkill = new java.util.concurrent.atomic.AtomicReference<>();

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                return new AgentPlan(
                    agentName, "1.0.0", "Instructions",
                    List.of(
                        new StepPlan.Builder("step_1")
                            .modelClass("FAST_CHEAP")
                            .systemPrompt("Step prompt")
                            .skill("security-hardening")
                            .build()
                    ),
                    Map.of(), 5
                );
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                capturedSkill.set(request.skill());
                return new StepExecutionResult(true, "Security checks complete", false, "", Map.of(), 20);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "{}", "", 10L);
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);
        var result = workflow.runAgent("run-skill-1", "sec-agent", "Audit security", "prod", "user1", AgentWorkflow.ExecutionContext.root());

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(capturedSkill.get()).isEqualTo("security-hardening");
    }
}

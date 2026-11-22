package com.agentplatform.orchestration.workflow;

import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.spec.model.HooksConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class InteractiveHITLApprovalTest {

    @Test
    @DisplayName("Retool-style HITL: Human operator can review and modify tool arguments before execution")
    void testHumanCanModifyToolArgumentsDuringApproval() {
        AtomicReference<Map<String, Object>> executedArgsRef = new AtomicReference<>();

        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                return new AgentPlan(
                    agentName,
                    "1.0.0",
                    "Instructions",
                    List.of(new StepPlan(
                        "refund_step",
                        "FAST_CHEAP",
                        null,
                        List.of("process_refund"),
                        null,
                        null,
                        "END"
                    )),
                    Map.of("process_refund", true),
                    10
                );
            }

            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                // Turn 1 requests tool; Turn 2 sees tool output and completes reasoning loop
                if (!request.fullPrompt().contains("[Tool process_refund Output]")) {
                    return new StepExecutionResult(
                        true,
                        "I will issue a refund of $500",
                        true,
                        "process_refund",
                        Map.of("orderId", "ORD-999", "amount", 500.0),
                        120
                    );
                } else {
                    return new StepExecutionResult(
                        true,
                        "Refund completed successfully with human-approved amount",
                        false,
                        null,
                        Map.of(),
                        45
                    );
                }
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                executedArgsRef.set(new HashMap<>(request.arguments()));
                return new ToolExecutionResult(
                    true,
                    Map.of("status", "SUCCESS", "refundedAmount", request.arguments().get("amount")),
                    null,
                    25
                );
            }

            @Override
            public SchemaValidationResult validateStepOutput(Map<String, Object> schema, String output) {
                return new SchemaValidationResult(true, List.of(), "");
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);

        // Run workflow in background thread to simulate pause
        Thread runnerThread = new Thread(() -> {
            workflow.runAgent("run-hitl-1", "support-agent", "Please refund order ORD-999", "prod", "user1", "tok");
        });
        runnerThread.start();

        // Wait until workflow reaches WAITING_APPROVAL
        long deadline = System.currentTimeMillis() + 3000;
        while (!"WAITING_APPROVAL".equals(workflow.getCurrentStatus()) && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException ignored) {}
        }

        assertThat(workflow.getCurrentStatus()).isEqualTo("WAITING_APPROVAL");

        // Inspect pending approval info
        AgentWorkflow.PendingApprovalInfo pending = workflow.getPendingApproval();
        assertThat(pending).isNotNull();
        assertThat(pending.toolName()).isEqualTo("process_refund");
        assertThat(pending.toolArguments().get("amount")).isEqualTo(500.0);

        // Reviewer approves with modified argument: reduce amount from $500 to $350
        workflow.submitApprovalDecision(new AgentWorkflow.HumanApprovalDecision(
            "run-hitl-1",
            true,
            "Reduced refund to $350 as customer agreed to partial store credit",
            Map.of("amount", 350.0, "reason", "PARTIAL_STORE_CREDIT")
        ));

        // Wait for workflow completion
        try {
            runnerThread.join(3000);
        } catch (InterruptedException ignored) {}

        assertThat(workflow.getCurrentStatus()).isEqualTo("COMPLETED");

        // Verify the tool executed with the human-modified arguments ($350, not $500!)
        Map<String, Object> executedArgs = executedArgsRef.get();
        assertThat(executedArgs).isNotNull();
        assertThat(executedArgs.get("amount")).isEqualTo(350.0);
        assertThat(executedArgs.get("reason")).isEqualTo("PARTIAL_STORE_CREDIT");
        assertThat(executedArgs.get("orderId")).isEqualTo("ORD-999");
    }
}

package com.agentplatform.messaging;

import com.agentplatform.api.RunLifecycleController;
import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.sink.AgentOutputSinkService;
import com.agentplatform.messaging.trigger.EventIngressService;
import com.agentplatform.orchestration.activity.PythonWorkerActivity;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.workflow.AgentWorkflow;
import com.agentplatform.orchestration.workflow.AgentWorkflowImpl;
import com.agentplatform.orchestration.workflow.TemporalClientProvider;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.PlatformStorage;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.SinkDef;
import com.agentplatform.spec.model.StepDef;
import com.agentplatform.spec.model.TriggerDef;
import com.agentplatform.spec.parser.SpecParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-End Test Suite for Event-Driven Architecture:
 * - Declarative Ingress Triggers (Kafka & AWS SQS)
 * - Distributed Redis CAS Idempotency Deduplication
 * - Declarative Egress Output Sinks (Kafka, AWS SQS FIFO, AWS SNS)
 * - In-Flight External Event Signaling (await_event DAG step & REST callback)
 */
class EventTriggerAndSinkE2ETest {

    private ObjectMapper objectMapper;
    private InMemoryClusterConfigStore clusterConfigStore;
    private PlatformStorage storage;
    private GitOpsSyncService gitopsService;
    private AgentOutputSinkService sinkService;
    private RunLifecycleController runController;
    private EventIngressService ingressService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        clusterConfigStore = new InMemoryClusterConfigStore();
        storage = new InMemoryStorage();
        gitopsService = new GitOpsSyncService(null, "default-tenant");
        sinkService = new AgentOutputSinkService(objectMapper, null, null, null);

        SessionRouter sessionRouter = new SessionRouter(new com.agentplatform.ephemeral.InMemoryEphemeralStateStore());
        HookExecutionEngine hookEngine = new HookExecutionEngine();
        RunResultPublisher eventPublisher = new InMemoryRunResultPublisher();
        TemporalClientProvider temporalProvider = new TemporalClientProvider(null, null);

        runController = new RunLifecycleController(
                storage,
                storage,
                storage,
                gitopsService,
                sessionRouter,
                hookEngine,
                eventPublisher,
                temporalProvider,
                null,
                sinkService
        );

        ingressService = new EventIngressService(
                storage,
                gitopsService,
                (agentName, prompt, input) -> {
                    var resp = runController.createAsyncRun(
                            agentName,
                            new RunLifecycleController.CreateRunRequest(prompt, input, null, "prod", "event-ingress", null)
                    );
                    var body = resp.getBody();
                    return new com.agentplatform.messaging.trigger.AgentRunLauncher.RunLaunchResult(
                            resp.getStatusCode().is2xxSuccessful(),
                            body != null ? body.runId() : null,
                            null
                    );
                },
                clusterConfigStore,
                objectMapper,
                null
        );
    }

    @Test
    @DisplayName("YAML Parser correctly deserializes triggers, sinks, and awaitEvent DAG steps")
    void testSpecParserTriggersAndSinks() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: order-processor-agent
              version: "1.0.0"
              environment: dev
            description: Event-driven payment and order orchestration
            modelClasses:
              small:
                provider: openai
                modelName: gpt-4o-mini
            triggers:
              - type: kafka
                enabled: true
                topic: orders.incoming
                consumerGroup: order-processor-cg
                filter: "$.status == 'NEW'"
                idempotencyKey: "$.orderId"
                inputMapping:
                  prompt: "$.description"
                  orderId: "$.orderId"
              - type: sqs
                enabled: true
                queueUrl: "https://sqs.us-east-1.amazonaws.com/123456789012/order-queue.fifo"
                queueName: "order-queue.fifo"
                idempotencyKey: "$.transactionId"
            sinks:
              - type: kafka
                enabled: true
                topic: orders.completed
                condition: "status == 'COMPLETED'"
                key: "{{context.agentName}}"
                payload:
                  runId: "{{context.runId}}"
                  status: "{{context.status}}"
                  output: "{{context.finalOutput}}"
              - type: sqs
                enabled: true
                queueUrl: "https://sqs.us-east-1.amazonaws.com/123456789012/order-alerts.fifo"
                messageGroupId: "{{context.agentName}}"
                condition: "status == 'COMPLETED'"
                payload:
                  event: "OrderProcessed"
                  runId: "{{context.runId}}"
            steps:
              - id: validate_order
                modelClass: small
                systemPrompt: "Validate incoming order"
              - id: await_external_payment
                awaitEvent: payment_confirmed
                eventCorrelationKey: "corr-{{context.runId}}"
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        assertThat(spec.metadata().name()).isEqualTo("order-processor-agent");
        assertThat(spec.triggers()).hasSize(2);
        assertThat(spec.sinks()).hasSize(2);
        assertThat(spec.steps()).hasSize(2);

        // Verify TriggerDef
        TriggerDef kafkaTrigger = spec.triggers().get(0);
        assertThat(kafkaTrigger.type()).isEqualTo("kafka");
        assertThat(kafkaTrigger.topic()).isEqualTo("orders.incoming");
        assertThat(kafkaTrigger.filter()).isEqualTo("$.status == 'NEW'");
        assertThat(kafkaTrigger.idempotencyKey()).isEqualTo("$.orderId");
        assertThat(kafkaTrigger.inputMapping()).containsEntry("orderId", "$.orderId");

        // Verify SinkDef
        SinkDef kafkaSink = spec.sinks().get(0);
        assertThat(kafkaSink.type()).isEqualTo("kafka");
        assertThat(kafkaSink.topic()).isEqualTo("orders.completed");
        assertThat(kafkaSink.condition()).isEqualTo("status == 'COMPLETED'");

        // Verify StepDef awaitEvent
        StepDef awaitStep = spec.steps().get(1);
        assertThat(awaitStep.awaitEvent()).isEqualTo("payment_confirmed");
        assertThat(awaitStep.eventCorrelationKey()).isEqualTo("corr-{{context.runId}}");
    }

    @Test
    @DisplayName("AgentOutputSinkService dispatches interpolated payloads to Kafka, SQS FIFO, and SNS sinks")
    void testOutputSinkDispatchAndConditionEvaluation() {
        SinkDef kafkaSink = SinkDef.kafka(
                "agent.completed.events",
                "{{context.agentName}}",
                "status == 'COMPLETED'",
                Map.of(
                        "runId", "{{context.runId}}",
                        "agent", "{{context.agentName}}",
                        "status", "{{context.status}}",
                        "tokens", "{{context.totalTokens}}",
                        "summary", "{{context.finalOutput}}"
                )
        );

        SinkDef sqsFifoSink = SinkDef.sqs(
                "https://sqs.us-east-1.amazonaws.com/123456789012/audit-log.fifo",
                "{{context.agentName}}",
                "status == 'COMPLETED'",
                Map.of(
                        "event", "AgentRunFinished",
                        "runId", "{{context.runId}}"
                )
        );

        SinkDef failureOnlySink = new SinkDef(
                "sns",
                true,
                null,
                null,
                null,
                "arn:aws:sns:us-east-1:123456789012:agent-alerts",
                null,
                null,
                null,
                "status == 'FAILED'",
                Map.of(),
                Map.of("alert", "Run {{context.runId}} failed with {{context.failureReason}}")
        );

        List<SinkDef> sinks = List.of(kafkaSink, sqsFifoSink, failureOnlySink);

        AgentOutputSinkService.SinkContext context = new AgentOutputSinkService.SinkContext(
                "run_abc123",
                "default-tenant",
                "payment-agent",
                "1.0.0",
                "prod",
                "COMPLETED",
                "Payment $450 charged successfully",
                null,
                180,
                240L,
                Map.of("customerId", "cust_999")
        );

        List<AgentOutputSinkService.DispatchedSinkEvent> events = sinkService.dispatchSinks(sinks, context);

        // Only Kafka and SQS FIFO should match (failureOnlySink condition status == 'FAILED' evaluates to false)
        assertThat(events).hasSize(2);

        AgentOutputSinkService.DispatchedSinkEvent kafkaEvent = events.stream()
                .filter(e -> "kafka".equals(e.sinkType()))
                .findFirst()
                .orElseThrow();
        assertThat(kafkaEvent.destination()).isEqualTo("agent.completed.events");
        assertThat(kafkaEvent.payloadJson()).contains("\"runId\":\"run_abc123\"");
        assertThat(kafkaEvent.payloadJson()).contains("\"agent\":\"payment-agent\"");
        assertThat(kafkaEvent.payloadJson()).contains("\"tokens\":\"180\"");
        assertThat(kafkaEvent.payloadJson()).contains("\"summary\":\"Payment $450 charged successfully\"");

        AgentOutputSinkService.DispatchedSinkEvent sqsEvent = events.stream()
                .filter(e -> "sqs".equals(e.sinkType()))
                .findFirst()
                .orElseThrow();
        assertThat(sqsEvent.destination()).isEqualTo("https://sqs.us-east-1.amazonaws.com/123456789012/audit-log.fifo");
        assertThat(sqsEvent.payloadJson()).contains("\"runId\":\"run_abc123\"");
        assertThat(sqsEvent.payloadJson()).contains("\"event\":\"AgentRunFinished\"");
    }

    @Test
    @DisplayName("EventIngressService triggers agent run, filters non-matching events, and deduplicates via Redis CAS")
    void testEventIngressKafkaAndSqsDeduplication() throws Exception {
        String agentYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: order-agent
              version: "1.0.0"
              environment: prod
            modelClasses:
              small:
                provider: openai
                modelName: gpt-4o-mini
            triggers:
              - type: kafka
                enabled: true
                topic: orders.incoming
                consumerGroup: cg-1
                filter: "$.status == 'NEW'"
                idempotencyKey: "$.orderId"
                inputMapping:
                  prompt: "$.summary"
                  orderId: "$.orderId"
              - type: sqs
                enabled: true
                queueUrl: "https://sqs.us-east-1.amazonaws.com/123456789012/tasks.fifo"
                queueName: "tasks.fifo"
                visibilityTimeoutSeconds: 30
                idempotencyKey: "$.taskId"
                inputMapping:
                  prompt: "$.summary"
            sinks:
              - type: kafka
                enabled: true
                topic: orders.completed
                condition: "status == 'COMPLETED'"
                payload:
                  status: "{{context.status}}"
            steps:
              - id: step1
                modelClass: small
                systemPrompt: "Process"
            """;

        AgentSpec spec = SpecParser.parseYaml(agentYaml);
        ingressService.registerAgentSpec(spec);
        storage.saveSpec("default-tenant", spec);

        // 1. Process matching Kafka Event
        String newOrderEvent = "{\"orderId\":\"ord_555\",\"status\":\"NEW\",\"summary\":\"Order for laptop\"}";
        List<EventIngressService.IngressOutcome> outcomes = ingressService.processKafkaEvent("orders.incoming", "ord_555", newOrderEvent);

        assertThat(outcomes).hasSize(1);
        EventIngressService.IngressOutcome firstOutcome = outcomes.get(0);
        assertThat(firstOutcome.status()).isEqualTo("TRIGGERED");
        assertThat(firstOutcome.agentName()).isEqualTo("order-agent");
        assertThat(firstOutcome.runId()).isNotNull();

        // 2. Duplicate Kafka Event with same orderId -> must be rejected by Redis CAS
        List<EventIngressService.IngressOutcome> dupOutcomes = ingressService.processKafkaEvent("orders.incoming", "ord_555", newOrderEvent);
        assertThat(dupOutcomes).hasSize(1);
        assertThat(dupOutcomes.get(0).status()).isEqualTo("DUPLICATE");
        assertThat(dupOutcomes.get(0).reason()).contains("Duplicate event skipped by Redis CAS");

        // 3. Filtered-out Kafka Event (status == 'CANCELLED') -> must be FILTERED_OUT
        String cancelledOrderEvent = "{\"orderId\":\"ord_777\",\"status\":\"CANCELLED\",\"summary\":\"Cancelled order\"}";
        List<EventIngressService.IngressOutcome> filteredOutcomes = ingressService.processKafkaEvent("orders.incoming", "ord_777", cancelledOrderEvent);
        assertThat(filteredOutcomes).hasSize(1);
        assertThat(filteredOutcomes.get(0).status()).isEqualTo("FILTERED_OUT");

        // 4. SQS Event Ingress
        String sqsTaskEvent = "{\"taskId\":\"task_888\",\"summary\":\"Process SQS batch\"}";
        List<EventIngressService.IngressOutcome> sqsOutcomes = ingressService.processSqsEvent(
                "https://sqs.us-east-1.amazonaws.com/123456789012/tasks.fifo",
                "msg_123",
                sqsTaskEvent,
                "receipt_handle_abc"
        );
        assertThat(sqsOutcomes).hasSize(1);
        assertThat(sqsOutcomes.get(0).status()).isEqualTo("TRIGGERED");
        assertThat(sqsOutcomes.get(0).agentName()).isEqualTo("order-agent");

        // 5. Duplicate SQS Event -> must be DUPLICATE
        List<EventIngressService.IngressOutcome> dupSqsOutcomes = ingressService.processSqsEvent(
                "https://sqs.us-east-1.amazonaws.com/123456789012/tasks.fifo",
                "msg_123",
                sqsTaskEvent,
                "receipt_handle_abc"
        );
        assertThat(dupSqsOutcomes).hasSize(1);
        assertThat(dupSqsOutcomes.get(0).status()).isEqualTo("DUPLICATE");
    }

    @Test
    @DisplayName("In-Flight Event Signaling: Agent pauses at await_event step and resumes when signal arrives")
    void testInFlightEventSignalingInWorkflow() throws Exception {
        PythonWorkerActivity mockActivity = new PythonWorkerActivity() {
            @Override
            public StepExecutionResult executeModelStep(StepExecutionRequest request) {
                return new StepExecutionResult(true, "Initiated payment request", false, "", Map.of(), 50);
            }

            @Override
            public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                return new ToolExecutionResult(true, "ok", "", 10L);
            }

            @Override
            public AgentPlan loadAgentPlan(String agentName, String environment) {
                return new AgentPlan(
                        agentName,
                        "1.0.0",
                        "Payment plan",
                        List.of(
                                new PythonWorkerActivity.StepPlan("init_step", "small", "Initiate payment", List.of(), null, null, "wait_step"),
                                PythonWorkerActivity.StepPlan.awaitEvent("wait_step", "payment_received", "corr-pay-123", "final_step"),
                                new PythonWorkerActivity.StepPlan("final_step", "small", "Finalize order after receipt", List.of(), null, null, null)
                        ),
                        Map.of(),
                        10
                );
            }
        };

        AgentWorkflowImpl workflow = new AgentWorkflowImpl(new HookExecutionEngine(), HooksConfig.empty(), mockActivity);

        CompletableFuture<AgentWorkflow.WorkflowExecutionResult> futureResult = CompletableFuture.supplyAsync(() ->
                workflow.runAgent("run-sig-test-1", "payment-flow-agent", "Charge customer", "dev", "user1", "tok1")
        );

        // Wait for workflow to advance and pause at the awaitEvent step
        for (int i = 0; i < 50; i++) {
            Thread.sleep(30);
            if (workflow.getCurrentStatus().startsWith("WAITING_EVENT")) {
                break;
            }
        }

        assertThat(workflow.getCurrentStatus()).isEqualTo("WAITING_EVENT_payment_received");

        // Deliver the asynchronous external signal
        String eventPayload = "{\"paymentStatus\":\"SETTLED\",\"transactionId\":\"tx_9999\",\"amount\":350}";
        workflow.deliverExternalEvent("payment_received", "corr-pay-123", eventPayload);

        // Workflow resumes and completes
        AgentWorkflow.WorkflowExecutionResult finalResult = futureResult.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(finalResult.status()).isEqualTo("COMPLETED");
        assertThat(workflow.getCurrentStatus()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("REST /events/callback endpoint signals workflow and logs audit checkpoint")
    void testEventCallbackEndpoint() {
        // Pre-create run record in storage
        String runId = "run_callback_test";
        storage.createRun(new RunRepository.RunRecord(
                runId,
                "default-tenant",
                "billing-agent",
                "1.0.0",
                "prod",
                "RUNNING",
                "TEMPORAL",
                "Process billing",
                null,
                0,
                0,
                0.0,
                Instant.now(),
                null
        ));

        RunLifecycleController.EventCallbackRequest callbackReq = new RunLifecycleController.EventCallbackRequest(
                "kyc_approved",
                runId,
                "{\"verificationStatus\":\"APPROVED\",\"reviewer\":\"ComplianceTeam\"}"
        );

        ResponseEntity<RunLifecycleController.EventCallbackResponse> response = runController.deliverEventCallback(callbackReq);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("DELIVERED");
        assertThat(response.getBody().correlationKey()).isEqualTo(runId);

        // Verify audit checkpoint recorded
        List<CheckpointStore.StepCheckpoint> checkpoints = storage.getCheckpoints(runId);
        assertThat(checkpoints).isNotEmpty();
        assertThat(checkpoints.stream().anyMatch(cp -> "event_callback_received".equals(cp.nodeName()))).isTrue();
    }
}

package com.agentplatform.messaging.trigger;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.TriggerDef;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Enterprise Event Ingress Trigger Service.
 * Bridges external event streams (Kafka topics, AWS SQS queues, Webhooks) into
 * autonomous agent executions.
 *
 * Capabilities:
 * 1. Declarative trigger filtering and event routing.
 * 2. Distributed idempotency via Redis CAS (SETNX) deduplication window.
 * 3. Payload-to-Context field mapping (JSONPath-style resolution).
 * 4. AWS SQS polling, message receipt handling, and automatic queue deletion on success.
 */
@NullMarked
public class EventIngressService {

    private static final Logger log = LoggerFactory.getLogger(EventIngressService.class);

    public record IngressOutcome(
        String status, // "TRIGGERED", "SKIPPED", "DUPLICATE", "FILTERED_OUT", "NO_MATCH", "ERROR"
        @Nullable String agentName,
        @Nullable String runId,
        @Nullable String deduplicationKey,
        @Nullable String reason
    ) {
        public static IngressOutcome triggered(String agentName, String runId, @Nullable String dedupKey) {
            return new IngressOutcome("TRIGGERED", agentName, runId, dedupKey, null);
        }

        public static IngressOutcome duplicate(String agentName, String dedupKey) {
            return new IngressOutcome("DUPLICATE", agentName, null, dedupKey, "Duplicate event skipped by Redis CAS idempotency lock");
        }

        public static IngressOutcome filteredOut(String agentName, String reason) {
            return new IngressOutcome("FILTERED_OUT", agentName, null, null, reason);
        }

        public static IngressOutcome noMatch(String reason) {
            return new IngressOutcome("NO_MATCH", null, null, null, reason);
        }

        public static IngressOutcome error(@Nullable String agentName, String reason) {
            return new IngressOutcome("ERROR", agentName, null, null, reason);
        }
    }

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final AgentRunLauncher runLauncher;
    private final ClusterConfigStore clusterConfigStore;
    private final ObjectMapper objectMapper;
    private final @Nullable SqsClient sqsClient;
    private final Map<String, AgentSpec> registeredSpecs = new ConcurrentHashMap<>();
    private static final int MAX_OUTCOMES_HISTORY = 500;
    private final ConcurrentLinkedDeque<IngressOutcome> processedOutcomes = new ConcurrentLinkedDeque<>();

    private void recordOutcome(IngressOutcome outcome) {
        processedOutcomes.add(outcome);
        while (processedOutcomes.size() > MAX_OUTCOMES_HISTORY) {
            processedOutcomes.pollFirst();
        }
    }

    public EventIngressService(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        AgentRunLauncher runLauncher,
        ClusterConfigStore clusterConfigStore,
        ObjectMapper objectMapper,
        @Nullable SqsClient sqsClient
    ) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.runLauncher = runLauncher;
        this.clusterConfigStore = clusterConfigStore;
        this.objectMapper = objectMapper;
        this.sqsClient = sqsClient;
    }

    public void registerAgentSpec(AgentSpec spec) {
        registeredSpecs.put(spec.metadata().name(), spec);
    }

    public List<IngressOutcome> getProcessedOutcomes() {
        return List.copyOf(processedOutcomes);
    }

    public void clearProcessedOutcomes() {
        processedOutcomes.clear();
    }

    /**
     * Process an incoming Kafka record and trigger matching agent DAGs.
     */
    public List<IngressOutcome> processKafkaEvent(String topic, @Nullable String key, String payload) {
        List<IngressOutcome> outcomes = new ArrayList<>();
        List<AgentSpec> candidateSpecs = findActiveSpecs();

        for (AgentSpec spec : candidateSpecs) {
            for (TriggerDef trigger : spec.triggers()) {
                if (!trigger.enabled()) {
                    continue;
                }
                if ("kafka".equalsIgnoreCase(trigger.type()) && topic.equalsIgnoreCase(trigger.topic())) {
                    IngressOutcome outcome = evaluateAndTrigger(spec, trigger, payload, key);
                    outcomes.add(outcome);
                    recordOutcome(outcome);
                }
            }
        }

        if (outcomes.isEmpty()) {
            IngressOutcome noMatch = IngressOutcome.noMatch("No active agents configured for Kafka topic: " + topic);
            outcomes.add(noMatch);
            recordOutcome(noMatch);
        }
        return outcomes;
    }

    /**
     * Process an incoming AWS SQS message and trigger matching agent DAGs.
     */
    public List<IngressOutcome> processSqsEvent(String queueUrl, String messageId, String body, @Nullable String receiptHandle) {
        List<IngressOutcome> outcomes = new ArrayList<>();
        List<AgentSpec> candidateSpecs = findActiveSpecs();

        for (AgentSpec spec : candidateSpecs) {
            for (TriggerDef trigger : spec.triggers()) {
                if (!trigger.enabled()) {
                    continue;
                }
                if ("sqs".equalsIgnoreCase(trigger.type())) {
                    boolean match = (trigger.queueUrl() != null && queueUrl.contains(trigger.queueUrl()))
                            || (trigger.queueName() != null && queueUrl.endsWith(trigger.queueName()));
                    if (match) {
                        IngressOutcome outcome = evaluateAndTrigger(spec, trigger, body, messageId);
                        outcomes.add(outcome);
                        recordOutcome(outcome);

                        // Delete message from queue if triggered, duplicate, or filtered out (prevents redelivery loops)
                        boolean shouldDelete = "TRIGGERED".equals(outcome.status())
                                || "DUPLICATE".equals(outcome.status())
                                || "FILTERED_OUT".equals(outcome.status());
                        if (shouldDelete && receiptHandle != null && sqsClient != null) {
                            try {
                                sqsClient.deleteMessage(DeleteMessageRequest.builder()
                                        .queueUrl(queueUrl)
                                        .receiptHandle(receiptHandle)
                                        .build());
                                log.debug("Deleted SQS message [{}] ({}) from queue [{}]", messageId, outcome.status(), queueUrl);
                            } catch (Exception e) {
                                log.warn("Failed to delete SQS message [{}] from queue [{}]: {}", messageId, queueUrl, e.getMessage());
                            }
                        } else if ("ERROR".equals(outcome.status()) && receiptHandle != null && sqsClient != null) {
                            if (trigger.dlqUrl() != null && !trigger.dlqUrl().isBlank()) {
                                try {
                                    sqsClient.sendMessage(software.amazon.awssdk.services.sqs.model.SendMessageRequest.builder()
                                            .queueUrl(trigger.dlqUrl())
                                            .messageBody(body)
                                            .build());
                                    sqsClient.deleteMessage(DeleteMessageRequest.builder()
                                            .queueUrl(queueUrl)
                                            .receiptHandle(receiptHandle)
                                            .build());
                                    log.info("Forwarded poisoned SQS message [{}] to DLQ [{}] and deleted from primary queue", messageId, trigger.dlqUrl());
                                } catch (Exception ex) {
                                    log.warn("Failed to forward SQS message [{}] to DLQ [{}]: {}", messageId, trigger.dlqUrl(), ex.getMessage());
                                }
                            } else if (outcome.reason() != null && outcome.reason().contains("Failed to parse payload as JSON")) {
                                try {
                                    sqsClient.deleteMessage(DeleteMessageRequest.builder()
                                            .queueUrl(queueUrl)
                                            .receiptHandle(receiptHandle)
                                            .build());
                                    log.warn("Deleted unparseable SQS poison pill [{}] from queue [{}] to prevent starvation", messageId, queueUrl);
                                } catch (Exception ex) {
                                    log.warn("Failed to delete unparseable SQS message [{}]: {}", messageId, ex.getMessage());
                                }
                            }
                        }
                    }
                }
            }
        }

        if (outcomes.isEmpty()) {
            IngressOutcome noMatch = IngressOutcome.noMatch("No active agents configured for SQS queue: " + queueUrl);
            outcomes.add(noMatch);
            recordOutcome(noMatch);

            // Acknowledge unmatched messages so poison pills do not create infinite polling loops
            if (receiptHandle != null && sqsClient != null) {
                try {
                    sqsClient.deleteMessage(DeleteMessageRequest.builder()
                            .queueUrl(queueUrl)
                            .receiptHandle(receiptHandle)
                            .build());
                    log.debug("Deleted unmatched SQS message [{}] from queue [{}]", messageId, queueUrl);
                } catch (Exception e) {
                    log.warn("Failed to delete unmatched SQS message [{}] from queue [{}]: {}", messageId, queueUrl, e.getMessage());
                }
            }
        }
        return outcomes;
    }

    /**
     * Poll an AWS SQS queue synchronously and process available messages.
     *
     * @param queueUrl the target SQS queue
     * @param maxMessages max messages to consume (1..10)
     * @return number of messages successfully processed
     */
    public int pollAndProcessSqsQueue(String queueUrl, int maxMessages) {
        if (sqsClient == null) {
            log.warn("Cannot poll SQS queue [{}]: sqsClient is null", queueUrl);
            return 0;
        }

        try {
            ReceiveMessageResponse resp = sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .maxNumberOfMessages(Math.min(maxMessages, 10))
                    .waitTimeSeconds(1)
                    .build());

            int processedCount = 0;
            for (Message msg : resp.messages()) {
                List<IngressOutcome> outcomes = processSqsEvent(queueUrl, msg.messageId(), msg.body(), msg.receiptHandle());
                boolean anyTriggered = outcomes.stream().anyMatch(o -> "TRIGGERED".equals(o.status()));
                if (anyTriggered) {
                    processedCount++;
                }
            }
            return processedCount;
        } catch (Exception e) {
            log.error("Error polling SQS queue [{}]: {}", queueUrl, e.getMessage(), e);
            return 0;
        }
    }

    /**
     * Process an external Webhook payload to trigger matching agent runs.
     */
    public List<IngressOutcome> processWebhookEvent(String webhookPath, Map<String, String> headers, String body) {
        List<IngressOutcome> outcomes = new ArrayList<>();
        List<AgentSpec> candidateSpecs = findActiveSpecs();

        for (AgentSpec spec : candidateSpecs) {
            for (TriggerDef trigger : spec.triggers()) {
                if (!trigger.enabled()) {
                    continue;
                }
                if ("webhook".equalsIgnoreCase(trigger.type())) {
                    IngressOutcome outcome = evaluateAndTrigger(spec, trigger, body, null);
                    outcomes.add(outcome);
                    recordOutcome(outcome);
                }
            }
        }

        if (outcomes.isEmpty()) {
            IngressOutcome noMatch = IngressOutcome.noMatch("No active agents configured for Webhook: " + webhookPath);
            outcomes.add(noMatch);
            recordOutcome(noMatch);
        }
        return outcomes;
    }

    private IngressOutcome evaluateAndTrigger(AgentSpec spec, TriggerDef trigger, String payload, @Nullable String defaultFallbackKey) {
        String agentName = spec.metadata().name();
        JsonNode rootNode;
        try {
            rootNode = objectMapper.readTree(payload);
        } catch (Exception e) {
            try {
                rootNode = objectMapper.readTree("\"" + payload + "\"");
            } catch (Exception ex) {
                return IngressOutcome.error(agentName, "Failed to parse payload as JSON: " + e.getMessage());
            }
        }

        // 1. Filter evaluation
        if (trigger.filter() != null && !trigger.filter().isBlank()) {
            if (!matchesFilter(trigger.filter(), payload, rootNode)) {
                log.info("Agent [{}] trigger filter [{}] did not match payload.", agentName, trigger.filter());
                return IngressOutcome.filteredOut(agentName, "Filter condition not satisfied: " + trigger.filter());
            }
        }

        // 2. Idempotency & Deduplication
        String dedupValue = extractDeduplicationValue(trigger.idempotencyKey(), payload, rootNode, defaultFallbackKey);
        String dedupRedisKey = "evt:dedup:" + agentName + ":" + dedupValue;
        boolean acquired = clusterConfigStore.compareAndSet(dedupRedisKey, null, "1");
        if (!acquired) {
            log.warn("Duplicate event detected for agent [{}] with key [{}]. Skipping execution.", agentName, dedupRedisKey);
            return IngressOutcome.duplicate(agentName, dedupRedisKey);
        }

        // 3. Input mapping
        Map<String, Object> inputMap = resolveInputMap(trigger.inputMapping(), payload, rootNode);
        String prompt = inputMap.containsKey("prompt")
                ? String.valueOf(inputMap.get("prompt"))
                : (inputMap.containsKey("query") ? String.valueOf(inputMap.get("query")) : "Event triggered: " + payload);

        // 4. Create and launch Agent Run
        try {
            AgentRunLauncher.RunLaunchResult launchResult = runLauncher.launchRun(agentName, prompt, inputMap);
            if (launchResult.success() && launchResult.runId() != null) {
                log.info("Successfully triggered agent [{}] run [{}] via event ingress.", agentName, launchResult.runId());
                return IngressOutcome.triggered(agentName, launchResult.runId(), dedupRedisKey);
            } else {
                clusterConfigStore.delete(dedupRedisKey);
                return IngressOutcome.error(agentName, launchResult.error() != null ? launchResult.error() : "Failed to launch run");
            }
        } catch (Exception e) {
            log.error("Failed to launch agent [{}] run for incoming event: {}", agentName, e.getMessage(), e);
            clusterConfigStore.delete(dedupRedisKey);
            return IngressOutcome.error(agentName, "Execution failure: " + e.getMessage());
        }
    }

    private boolean matchesFilter(String filter, String rawPayload, JsonNode rootNode) {
        String trimmed = filter.trim();
        if (trimmed.contains("==")) {
            String[] parts = trimmed.split("==", 2);
            String path = parts[0].trim();
            String expected = parts[1].trim().replace("'", "").replace("\"", "");

            JsonNode targetNode = resolveJsonPath(rootNode, path);
            if (targetNode == null || targetNode.isMissingNode() || targetNode.isNull()) {
                return false;
            }
            return expected.equalsIgnoreCase(targetNode.asText());
        }

        // Substring fallback
        return rawPayload.contains(trimmed);
    }

    private String extractDeduplicationValue(
            @Nullable String idempotencyKey,
            String rawPayload,
            JsonNode rootNode,
            @Nullable String defaultFallback
    ) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            JsonNode node = resolveJsonPath(rootNode, idempotencyKey);
            if (node != null && !node.isMissingNode() && !node.isNull()) {
                return node.asText();
            }
        }
        if (defaultFallback != null && !defaultFallback.isBlank()) {
            return defaultFallback;
        }
        return Integer.toHexString(rawPayload.hashCode());
    }

    private @Nullable JsonNode resolveJsonPath(JsonNode rootNode, String path) {
        String cleanPath = path.startsWith("$.") ? path.substring(2) : path;
        String[] tokens = cleanPath.split("\\.");
        JsonNode current = rootNode;
        for (String token : tokens) {
            if (current == null || !current.has(token)) {
                return null;
            }
            current = current.get(token);
        }
        return current;
    }

    private Map<String, Object> resolveInputMap(
            @Nullable Map<String, Object> inputMapping,
            String rawPayload,
            JsonNode rootNode
    ) {
        Map<String, Object> map = new HashMap<>();
        if (inputMapping != null && !inputMapping.isEmpty()) {
            for (Map.Entry<String, Object> entry : inputMapping.entrySet()) {
                String path = String.valueOf(entry.getValue());
                JsonNode valNode = resolveJsonPath(rootNode, path);
                if (valNode != null && !valNode.isMissingNode() && !valNode.isNull()) {
                    map.put(entry.getKey(), valNode.asText());
                }
            }
        } else {
            map.put("payload", rawPayload);
            if (rootNode.isObject()) {
                rootNode.fields().forEachRemaining(entry -> {
                    if (entry.getValue().isValueNode()) {
                        map.put(entry.getKey(), entry.getValue().asText());
                    }
                });
            }
        }
        return map;
    }

    private List<AgentSpec> findActiveSpecs() {
        Map<String, AgentSpec> candidates = new LinkedHashMap<>(registeredSpecs);
        try {
            List<AgentSpec> repoSpecs = agentRepo.listAllSpecs("default-tenant");
            for (AgentSpec s : repoSpecs) {
                candidates.putIfAbsent(s.metadata().name(), s);
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(candidates.values());
    }
}

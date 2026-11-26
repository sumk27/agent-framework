package com.agentplatform.messaging.sink;

import com.agentplatform.spec.model.SinkDef;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.PublishRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Enterprise Output Sink Service.
 * Evaluates declarative egress sinks configured in AgentSpec and routes execution outputs,
 * structured events, metrics, and failure alerts to Kafka topics, AWS SQS queues
 * (standard & .fifo), AWS SNS topics, and external Webhooks.
 */
public class AgentOutputSinkService {

    private static final Logger log = LoggerFactory.getLogger(AgentOutputSinkService.class);

    public record SinkContext(
        String runId,
        String tenantId,
        String agentName,
        String version,
        String environment,
        String status,
        @Nullable String finalOutput,
        @Nullable String failureReason,
        int totalTokens,
        long durationMs,
        Map<String, Object> stateTreeSnapshot
    ) {}

    public record DispatchedSinkEvent(
        String runId,
        String agentName,
        String sinkType,
        String destination,
        String payloadJson,
        Instant dispatchedAt
    ) {}

    private final ObjectMapper objectMapper;
    private final @Nullable Producer<String, String> kafkaProducer;
    private final @Nullable SqsClient sqsClient;
    private final @Nullable SnsClient snsClient;
    private final HttpClient httpClient;
    private final List<DispatchedSinkEvent> dispatchedEvents = new CopyOnWriteArrayList<>();

    public AgentOutputSinkService(
        ObjectMapper objectMapper,
        @Nullable Producer<String, String> kafkaProducer,
        @Nullable SqsClient sqsClient,
        @Nullable SnsClient snsClient
    ) {
        this.objectMapper = objectMapper;
        this.kafkaProducer = kafkaProducer;
        this.sqsClient = sqsClient;
        this.snsClient = snsClient;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    }

    public List<DispatchedSinkEvent> getDispatchedEvents() {
        return Collections.unmodifiableList(dispatchedEvents);
    }

    public List<DispatchedSinkEvent> getDispatchedEventsForRun(String runId) {
        return dispatchedEvents.stream()
            .filter(e -> e.runId().equals(runId))
            .toList();
    }

    public void clearDispatchedEvents() {
        dispatchedEvents.clear();
    }

    /**
     * Evaluates and dispatches all matching sinks for an agent execution outcome.
     */
    public List<DispatchedSinkEvent> dispatchSinks(List<SinkDef> sinks, SinkContext context) {
        if (sinks == null || sinks.isEmpty()) {
            return List.of();
        }

        List<DispatchedSinkEvent> emitted = new ArrayList<>();

        for (SinkDef sink : sinks) {
            if (!sink.enabled()) {
                continue;
            }

            if (!matchesCondition(sink.condition(), context)) {
                log.debug("Sink [{}] condition '{}' did not match for run {}", sink.type(), sink.condition(), context.runId());
                continue;
            }

            String payloadJson = renderPayload(sink.payload(), context);
            String sinkType = sink.type();

            switch (sinkType) {
                case "kafka" -> {
                    String topic = sink.topic() != null ? resolveText(sink.topic(), context) : "agent.runs.output";
                    String key = sink.key() != null ? resolveText(sink.key(), context) : context.tenantId() + "#" + context.agentName();
                    sendKafka(topic, key, payloadJson, sink.headers(), context);
                    var event = new DispatchedSinkEvent(context.runId(), context.agentName(), "kafka", topic, payloadJson, Instant.now());
                    dispatchedEvents.add(event);
                    emitted.add(event);
                }
                case "sqs" -> {
                    String queueUrl = sink.queueUrl() != null ? resolveText(sink.queueUrl(), context) : "https://sqs.local/queue";
                    String msgGroup = sink.messageGroupId() != null ? resolveText(sink.messageGroupId(), context) : null;
                    String dedupId = sink.messageDeduplicationId() != null ? resolveText(sink.messageDeduplicationId(), context) : null;
                    sendSqs(queueUrl, payloadJson, msgGroup, dedupId, context);
                    var event = new DispatchedSinkEvent(context.runId(), context.agentName(), "sqs", queueUrl, payloadJson, Instant.now());
                    dispatchedEvents.add(event);
                    emitted.add(event);
                }
                case "sns" -> {
                    String topicArn = sink.topicArn() != null ? resolveText(sink.topicArn(), context) : "arn:aws:sns:local:topic";
                    sendSns(topicArn, payloadJson, context);
                    var event = new DispatchedSinkEvent(context.runId(), context.agentName(), "sns", topicArn, payloadJson, Instant.now());
                    dispatchedEvents.add(event);
                    emitted.add(event);
                }
                case "webhook" -> {
                    String url = sink.url() != null ? resolveText(sink.url(), context) : null;
                    if (url != null && !url.isBlank()) {
                        sendWebhook(url, payloadJson);
                        var event = new DispatchedSinkEvent(context.runId(), context.agentName(), "webhook", url, payloadJson, Instant.now());
                        dispatchedEvents.add(event);
                        emitted.add(event);
                    }
                }
                default -> log.warn("Unsupported sink type '{}' for run {}", sinkType, context.runId());
            }
        }

        return emitted;
    }

    private boolean matchesCondition(@Nullable String condition, SinkContext context) {
        if (condition == null || condition.isBlank()) {
            return true;
        }

        String cond = condition.trim();
        String status = context.status();

        if (cond.contains("status == 'COMPLETED'") || cond.contains("status=='COMPLETED'")) {
            return "COMPLETED".equalsIgnoreCase(status);
        }
        if (cond.contains("status == 'FAILED'") || cond.contains("status=='FAILED'")) {
            return "FAILED".equalsIgnoreCase(status);
        }
        if (cond.contains("status == 'REJECTED'") || cond.contains("status=='REJECTED'")) {
            return "REJECTED".equalsIgnoreCase(status);
        }
        if (cond.contains("status != 'COMPLETED'")) {
            return !"COMPLETED".equalsIgnoreCase(status);
        }

        return true;
    }

    private String renderPayload(@Nullable Map<String, Object> templateMap, SinkContext context) {
        if (templateMap == null || templateMap.isEmpty()) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("runId", context.runId());
            fallback.put("tenantId", context.tenantId());
            fallback.put("agentName", context.agentName());
            fallback.put("agentVersion", context.version());
            fallback.put("environment", context.environment());
            fallback.put("status", context.status());
            fallback.put("output", context.finalOutput() != null ? context.finalOutput() : "");
            fallback.put("failureReason", context.failureReason() != null ? context.failureReason() : "");
            fallback.put("totalTokens", context.totalTokens());
            fallback.put("durationMs", context.durationMs());
            fallback.put("completedAt", Instant.now().toString());
            try {
                return objectMapper.writeValueAsString(fallback);
            } catch (JsonProcessingException e) {
                return "{}";
            }
        }

        Map<String, Object> resolved = resolveMapRecursively(templateMap, context);
        try {
            return objectMapper.writeValueAsString(resolved);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize sink payload for run {}: {}", context.runId(), e.getMessage());
            return "{}";
        }
    }

    private Map<String, Object> resolveMapRecursively(Map<String, Object> source, SinkContext context) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof String strVal) {
                result.put(key, resolveValue(strVal, context));
            } else if (value instanceof Map<?, ?> mapVal) {
                Map<String, Object> nested = new HashMap<>();
                for (Map.Entry<?, ?> nEntry : mapVal.entrySet()) {
                    if (nEntry.getKey() != null && nEntry.getValue() != null) {
                        nested.put(String.valueOf(nEntry.getKey()), nEntry.getValue());
                    }
                }
                result.put(key, resolveMapRecursively(nested, context));
            } else {
                result.put(key, value);
            }
        }
        return result;
    }

    private Object resolveValue(String text, SinkContext context) {
        if (text.startsWith("{{") && text.endsWith("}}")) {
            String expr = text.substring(2, text.length() - 2).trim();
            return extractValue(expr, context);
        }
        return resolveText(text, context);
    }

    private String resolveText(String text, SinkContext context) {
        String result = text;
        result = result.replace("{{context.runId}}", context.runId())
                       .replace("{{runId}}", context.runId())
                       .replace("{{context.agentName}}", context.agentName())
                       .replace("{{agentName}}", context.agentName())
                       .replace("{{context.tenantId}}", context.tenantId())
                       .replace("{{tenantId}}", context.tenantId())
                       .replace("{{context.environment}}", context.environment())
                       .replace("{{environment}}", context.environment())
                       .replace("{{context.status}}", context.status())
                       .replace("{{status}}", context.status())
                       .replace("{{context.finalOutput}}", context.finalOutput() != null ? context.finalOutput() : "")
                       .replace("{{finalOutput}}", context.finalOutput() != null ? context.finalOutput() : "")
                       .replace("{{context.output}}", context.finalOutput() != null ? context.finalOutput() : "")
                       .replace("{{output}}", context.finalOutput() != null ? context.finalOutput() : "")
                       .replace("{{context.failureReason}}", context.failureReason() != null ? context.failureReason() : "")
                       .replace("{{failureReason}}", context.failureReason() != null ? context.failureReason() : "")
                       .replace("{{context.totalTokens}}", String.valueOf(context.totalTokens()))
                       .replace("{{totalTokens}}", String.valueOf(context.totalTokens()))
                       .replace("{{context.durationMs}}", String.valueOf(context.durationMs()))
                       .replace("{{durationMs}}", String.valueOf(context.durationMs()));

        if (context.stateTreeSnapshot() != null && context.stateTreeSnapshot().get("context") instanceof Map<?, ?> ctxMap) {
            for (Map.Entry<?, ?> e : ctxMap.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    result = result.replace("{{context." + e.getKey() + "}}", String.valueOf(e.getValue()));
                }
            }
        }

        return result;
    }

    private Object extractValue(String expr, SinkContext context) {
        return switch (expr) {
            case "context.runId", "runId" -> context.runId();
            case "context.agentName", "agentName" -> context.agentName();
            case "context.tenantId", "tenantId" -> context.tenantId();
            case "context.environment", "environment" -> context.environment();
            case "status" -> context.status();
            case "finalOutput", "output" -> context.finalOutput() != null ? context.finalOutput() : "";
            case "failureReason" -> context.failureReason() != null ? context.failureReason() : "";
            case "metrics.totalTokens", "totalTokens" -> context.totalTokens();
            case "metrics.durationMs", "durationMs" -> context.durationMs();
            default -> {
                if (expr.startsWith("steps.") && context.stateTreeSnapshot() != null) {
                    // e.g. steps.step_1.output
                    Object val = extractFromStateTree(expr, context.stateTreeSnapshot());
                    yield val != null ? val : resolveText("{{" + expr + "}}", context);
                }
                yield resolveText("{{" + expr + "}}", context);
            }
        };
    }

    private @Nullable Object extractFromStateTree(String path, Map<String, Object> snapshot) {
        String[] parts = path.split("\\.");
        if (parts.length >= 3 && "steps".equals(parts[0])) {
            String stepId = parts[1];
            if (snapshot.get("steps") instanceof Map<?, ?> stepsMap) {
                Object stepObj = stepsMap.get(stepId);
                if (stepObj instanceof Map<?, ?> stepData) {
                    Object outputObj = stepData.get("output");
                    if (parts.length == 3 && "output".equals(parts[2])) {
                        return outputObj;
                    }
                    if (parts.length > 3 && outputObj instanceof Map<?, ?> outMap) {
                        return outMap.get(parts[3]);
                    }
                }
            }
        }
        return null;
    }

    private void sendKafka(String topic, String key, String payload, @Nullable Map<String, String> headers, SinkContext context) {
        if (kafkaProducer == null) {
            log.info("[SIMULATED KAFKA SINK] Dispatched to topic '{}', key '{}': {}", topic, key, payload);
            return;
        }

        try {
            ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    record.headers().add(new RecordHeader(h.getKey(), resolveText(h.getValue(), context).getBytes(StandardCharsets.UTF_8)));
                }
            }
            kafkaProducer.send(record, (metadata, exception) -> {
                if (exception != null) {
                    log.warn("Failed to publish to Kafka sink topic {}: {}", topic, exception.getMessage());
                } else {
                    log.debug("Successfully published to Kafka sink topic {} at offset {}", topic, metadata.offset());
                }
            });
        } catch (Exception e) {
            log.warn("Error dispatching to Kafka sink topic {}: {}", topic, e.getMessage());
        }
    }

    private void sendSqs(String queueUrl, String payload, @Nullable String messageGroupId, @Nullable String dedupId, SinkContext context) {
        if (sqsClient == null) {
            log.info("[SIMULATED SQS SINK] Dispatched to queue '{}' (group={}, dedup={}): {}", queueUrl, messageGroupId, dedupId, payload);
            return;
        }

        try {
            var builder = SendMessageRequest.builder()
                .queueUrl(queueUrl)
                .messageBody(payload);

            if (queueUrl.endsWith(".fifo") || messageGroupId != null) {
                String finalGroup = messageGroupId != null ? messageGroupId : context.agentName();
                String finalDedup = dedupId != null ? dedupId : context.runId();
                builder.messageGroupId(finalGroup);
                builder.messageDeduplicationId(finalDedup);
            }

            sqsClient.sendMessage(builder.build());
            log.debug("Successfully published to SQS sink queue {}", queueUrl);
        } catch (Exception e) {
            log.warn("Error dispatching to SQS sink queue {}: {}", queueUrl, e.getMessage());
        }
    }

    private void sendSns(String topicArn, String payload, SinkContext context) {
        if (snsClient == null) {
            log.info("[SIMULATED SNS SINK] Dispatched to topic ARN '{}': {}", topicArn, payload);
            return;
        }

        try {
            snsClient.publish(PublishRequest.builder()
                .topicArn(topicArn)
                .message(payload)
                .build());
            log.debug("Successfully published to SNS sink topic {}", topicArn);
        } catch (Exception e) {
            log.warn("Error dispatching to SNS sink topic {}: {}", topicArn, e.getMessage());
        }
    }

    private void sendWebhook(String url, String payload) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("User-Agent", "AgentPlatform-OutputSink/1.0")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
            log.debug("Successfully dispatched webhook to {}", url);
        } catch (Exception e) {
            log.warn("Error dispatching webhook sink to {}: {}", url, e.getMessage());
        }
    }
}

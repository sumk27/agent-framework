package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Declarative Egress Output Sink Definition.
 * Routes agent execution outputs, metrics, or failure events to downstream
 * queuing and messaging systems: Kafka, AWS SQS (standard & .fifo), AWS SNS, or Webhooks.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SinkDef(
    @JsonProperty("type") String type, // "kafka", "sqs", "sns", "webhook"
    @JsonProperty("enabled") boolean enabled,
    @JsonProperty("topic") @Nullable String topic,
    @JsonProperty("key") @Nullable String key, // Partition key or Kafka key expression
    @JsonProperty("queueUrl") @Nullable String queueUrl,
    @JsonProperty("topicArn") @Nullable String topicArn,
    @JsonProperty("url") @Nullable String url, // for webhooks
    @JsonProperty("messageGroupId") @Nullable String messageGroupId, // for SQS FIFO
    @JsonProperty("messageDeduplicationId") @Nullable String messageDeduplicationId, // for SQS FIFO
    @JsonProperty("condition") @Nullable String condition, // e.g. "status == 'COMPLETED'", "status == 'FAILED'"
    @JsonProperty("headers") @Nullable Map<String, String> headers,
    @JsonProperty("payload") @Nullable Map<String, Object> payload
) {
    public SinkDef {
        type = (type == null || type.isBlank()) ? "kafka" : type.toLowerCase();
    }

    public static SinkDef kafka(String topic, @Nullable String key, @Nullable String condition, @Nullable Map<String, Object> payload) {
        return new SinkDef("kafka", true, topic, key, null, null, null, null, null, condition, null, payload);
    }

    public static SinkDef sqs(String queueUrl, @Nullable String messageGroupId, @Nullable String condition, @Nullable Map<String, Object> payload) {
        return new SinkDef("sqs", true, null, null, queueUrl, null, null, messageGroupId, null, condition, null, payload);
    }

    public static SinkDef sns(String topicArn, @Nullable String condition, @Nullable Map<String, Object> payload) {
        return new SinkDef("sns", true, null, null, null, topicArn, null, null, null, condition, null, payload);
    }
}

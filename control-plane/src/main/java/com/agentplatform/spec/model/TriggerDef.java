package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Declarative Ingress Trigger Definition.
 * Allows an agent to be activated automatically by events from Kafka topics,
 * AWS SQS queues, or external webhook endpoints.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TriggerDef(
    @JsonProperty("type") String type, // "kafka", "sqs", "webhook"
    @JsonProperty("enabled") boolean enabled,
    @JsonProperty("topic") @Nullable String topic,
    @JsonProperty("consumerGroup") @Nullable String consumerGroup,
    @JsonProperty("queueUrl") @Nullable String queueUrl,
    @JsonProperty("queueName") @Nullable String queueName,
    @JsonProperty("visibilityTimeoutSeconds") @Nullable Integer visibilityTimeoutSeconds,
    @JsonProperty("filter") @Nullable String filter, // e.g. JSONPath expression (e.g. "$.amount > 100")
    @JsonProperty("idempotencyKey") @Nullable String idempotencyKey, // JSONPath expression for deduplication (e.g. "$.orderId")
    @JsonProperty("inputMapping") @Nullable Map<String, Object> inputMapping,
    @JsonProperty("dlqUrl") @Nullable String dlqUrl
) {
    public TriggerDef {
        type = (type == null || type.isBlank()) ? "kafka" : type.toLowerCase();
    }

    public TriggerDef(
        String type,
        boolean enabled,
        @Nullable String topic,
        @Nullable String consumerGroup,
        @Nullable String queueUrl,
        @Nullable String queueName,
        @Nullable Integer visibilityTimeoutSeconds,
        @Nullable String filter,
        @Nullable String idempotencyKey,
        @Nullable Map<String, Object> inputMapping
    ) {
        this(type, enabled, topic, consumerGroup, queueUrl, queueName, visibilityTimeoutSeconds, filter, idempotencyKey, inputMapping, null);
    }

    public static TriggerDef kafka(String topic, String consumerGroup, @Nullable String filter, @Nullable String idempotencyKey) {
        return new TriggerDef("kafka", true, topic, consumerGroup, null, null, null, filter, idempotencyKey, null);
    }

    public static TriggerDef sqs(String queueUrl, @Nullable Integer visibilityTimeout, @Nullable String idempotencyKey) {
        return new TriggerDef("sqs", true, null, null, queueUrl, null, visibilityTimeout, null, idempotencyKey, null);
    }
}

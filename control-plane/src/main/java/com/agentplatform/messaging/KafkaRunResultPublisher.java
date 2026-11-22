package com.agentplatform.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;

/**
 * Apache Kafka Implementation of RunResultPublisher.
 * Emits durable agent execution events onto a partitioned Kafka topic
 * with fail-open resilience, feeding ClickHouse/OLAP analytics pipelines.
 */
public class KafkaRunResultPublisher implements RunResultPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaRunResultPublisher.class);

    private final Producer<String, String> producer;
    private final String topic;
    private final ObjectMapper objectMapper;

    public KafkaRunResultPublisher(Producer<String, String> producer, String topic) {
        this.producer = producer;
        this.topic = topic;
        this.objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @Override
    public CompletableFuture<Void> publishRunResult(ExecutionEventRecord event) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        try {
            String jsonPayload = objectMapper.writeValueAsString(event);
            String partitionKey = event.tenantId() + "#" + event.agentName();

            ProducerRecord<String, String> record = new ProducerRecord<>(topic, partitionKey, jsonPayload);

            producer.send(record, (RecordMetadata metadata, Exception exception) -> {
                if (exception != null) {
                    log.warn("Failed to publish run result to Kafka topic {}: {}", topic, exception.getMessage(), exception);
                    // Invariant: Observability/analytics streaming fails open
                    future.complete(null);
                } else {
                    log.debug("Published run result to Kafka [{}] offset: {}", topic, metadata.offset());
                    future.complete(null);
                }
            });
        } catch (Exception e) {
            log.warn("Serialization failed for run result event {}: {}", event.eventId(), e.getMessage(), e);
            future.complete(null);
        }
        return future;
    }

    @Override
    public CompletableFuture<Void> publishAgentSnapshot(AgentSnapshotRecord snapshot) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        try {
            String jsonPayload = objectMapper.writeValueAsString(snapshot);
            String partitionKey = snapshot.tenantId() + "#" + snapshot.agentName();
            String snapshotTopic = topic.endsWith("-snapshots") ? topic : topic + "-snapshots";

            ProducerRecord<String, String> record = new ProducerRecord<>(snapshotTopic, partitionKey, jsonPayload);

            producer.send(record, (RecordMetadata metadata, Exception exception) -> {
                if (exception != null) {
                    log.warn("Failed to publish agent snapshot to Kafka topic {}: {}", snapshotTopic, exception.getMessage(), exception);
                    future.complete(null);
                } else {
                    log.debug("Published agent snapshot to Kafka [{}] offset: {}", snapshotTopic, metadata.offset());
                    future.complete(null);
                }
            });
        } catch (Exception e) {
            log.warn("Serialization failed for agent snapshot {}: {}", snapshot.snapshotId(), e.getMessage(), e);
            future.complete(null);
        }
        return future;
    }

    @Override
    public void close() {
        try {
            producer.close();
        } catch (Exception e) {
            log.warn("Error closing Kafka producer: {}", e.getMessage(), e);
        }
    }
}

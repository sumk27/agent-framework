package com.agentplatform.messaging;

import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RunResultPublisherTest {

    @Test
    @DisplayName("InMemoryRunResultPublisher records execution events for dev and assertions")
    void shouldPublishToInMemoryPublisher() {
        InMemoryRunResultPublisher publisher = new InMemoryRunResultPublisher();

        ExecutionEventRecord event = new ExecutionEventRecord(
            UUID.randomUUID().toString(),
            "run_test_001",
            "tenant-acme",
            "customer-support-agent",
            "1.0.0",
            "prod",
            "COMPLETED",
            "Help with return",
            "Processed return",
            150,
            420,
            0.0015,
            null,
            Instant.now(),
            Map.of("channel", "web-chat")
        );

        publisher.publishRunResult(event).join();

        assertThat(publisher.getPublishedEvents()).hasSize(1);
        ExecutionEventRecord recorded = publisher.getPublishedEvents().get(0);
        assertThat(recorded.runId()).isEqualTo("run_test_001");
        assertThat(recorded.totalTokens()).isEqualTo(150);
        assertThat(recorded.costUsd()).isEqualTo(0.0015);
    }

    @Test
    @DisplayName("KafkaRunResultPublisher sends JSON records to target Kafka topic for ClickHouse ingestion")
    void shouldPublishToKafkaTopic() {
        MockProducer<String, String> mockProducer = new MockProducer<>(true, new StringSerializer(), new StringSerializer());
        KafkaRunResultPublisher kafkaPublisher = new KafkaRunResultPublisher(mockProducer, "agent-run-results-v1");

        ExecutionEventRecord event = new ExecutionEventRecord(
            UUID.randomUUID().toString(),
            "run_kafka_002",
            "tenant-acme",
            "billing-agent",
            "2.1.0",
            "prod",
            "COMPLETED",
            "Invoice lookup",
            "Invoice #999 paid",
            200,
            350,
            0.002,
            null,
            Instant.now(),
            Map.of("region", "eu-central-1")
        );

        kafkaPublisher.publishRunResult(event).join();

        assertThat(mockProducer.history()).hasSize(1);
        var record = mockProducer.history().get(0);
        assertThat(record.topic()).isEqualTo("agent-run-results-v1");
        assertThat(record.key()).isEqualTo("tenant-acme#billing-agent");
        assertThat(record.value()).contains("run_kafka_002");
        assertThat(record.value()).contains("billing-agent");
        assertThat(record.value()).contains("0.002");
    }
}

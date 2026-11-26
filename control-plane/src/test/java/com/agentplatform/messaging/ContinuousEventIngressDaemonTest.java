package com.agentplatform.messaging;

import com.agentplatform.config.PlatformProperties;
import com.agentplatform.messaging.trigger.ContinuousEventIngressDaemon;
import com.agentplatform.messaging.trigger.EventIngressService;
import com.agentplatform.spec.model.StepDef;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ContinuousEventIngressDaemonTest {

    @Test
    @DisplayName("ContinuousEventIngressDaemon starts and stops cleanly as SmartLifecycle")
    void testDaemonLifecycle() throws InterruptedException {
        EventIngressService ingressService = Mockito.mock(EventIngressService.class);
        PlatformProperties properties = new PlatformProperties(
            null, null,
            new PlatformProperties.Messaging("localhost:9092", "agent-events"),
            null, null, null, null, null, null, null, null, null
        );

        ContinuousEventIngressDaemon daemon = new ContinuousEventIngressDaemon(
            ingressService, properties, null, List.of()
        );

        assertThat(daemon.isRunning()).isFalse();

        daemon.start();
        assertThat(daemon.isRunning()).isTrue();

        Thread.sleep(50);

        daemon.stop();
        assertThat(daemon.isRunning()).isFalse();
    }

    @Test
    @DisplayName("ContinuousEventIngressDaemon polls Kafka records and dispatches to EventIngressService")
    void testKafkaIngressPolling() throws InterruptedException {
        EventIngressService ingressService = Mockito.mock(EventIngressService.class);
        PlatformProperties properties = new PlatformProperties(
            null, null,
            new PlatformProperties.Messaging("localhost:9092", "agent-events"),
            null, null, null, null, null, null, null, null, null
        );

        Consumer<String, String> mockConsumer = Mockito.mock();
        ConsumerRecord<String, String> record = new ConsumerRecord<>("orders.incoming", 0, 0L, "ord-123", "{\"status\":\"NEW\"}");
        ConsumerRecords<String, String> records = new ConsumerRecords<>(Map.of(
            new TopicPartition("orders.incoming", 0), List.of(record)
        ));

        Mockito.when(mockConsumer.poll(Mockito.any(Duration.class)))
            .thenReturn(records)
            .thenReturn(ConsumerRecords.empty());

        ContinuousEventIngressDaemon daemon = new ContinuousEventIngressDaemon(
            ingressService, properties, null, List.of(),
            mockConsumer, List.of("orders.incoming")
        );

        daemon.start();
        Thread.sleep(100);
        daemon.stop();

        Mockito.verify(mockConsumer).subscribe(List.of("orders.incoming"));
        Mockito.verify(ingressService, Mockito.atLeastOnce()).processKafkaEvent("orders.incoming", "ord-123", "{\"status\":\"NEW\"}");
    }

    @Test
    @DisplayName("StepDef supports step-level skill scoping")
    void testStepLevelSkillScoping() {
        StepDef step = StepDef.builder("migrate_database")
            .modelClass("FAST_CHEAP")
            .systemPrompt("Generate migration script")
            .tools(List.of("postgres_query"))
            .skill("postgres-best-practices")
            .build();

        assertThat(step.id()).isEqualTo("migrate_database");
        assertThat(step.skill()).isEqualTo("postgres-best-practices");
        assertThat(step.tools()).containsExactly("postgres_query");

        StepDef copy = step.toBuilder().skill("sql-tuning").build();
        assertThat(copy.skill()).isEqualTo("sql-tuning");
    }
}

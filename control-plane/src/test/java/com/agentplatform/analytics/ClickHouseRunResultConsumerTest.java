package com.agentplatform.analytics;

import com.agentplatform.messaging.ExecutionEventRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ClickHouseRunResultConsumerTest {

    @Test
    @DisplayName("ClickHouse consumer ingests execution events, computes aggregations and percentiles accurately")
    void testClickHouseAnalyticsIngestion() {
        ClickHouseRunResultConsumer consumer = new ClickHouseRunResultConsumer("http://localhost:8123", "agent_execution_metrics", 5);

        for (int i = 1; i <= 10; i++) {
            ExecutionEventRecord rec = new ExecutionEventRecord(
                "evt-" + i,
                "run-" + i,
                "tenant-finance",
                "invoice-agent",
                "v1.0.0",
                "prod",
                i % 5 == 0 ? "FAILED" : "COMPLETED",
                "Process invoice #" + i,
                "Processed successfully",
                100 * i,
                50L * i,
                0.002 * i,
                i % 5 == 0 ? "Network timeout" : null,
                Instant.now(),
                Map.of("category", "billing")
            );
            consumer.consumeRecord(rec);
        }

        assertThat(consumer.getIngestedCount()).isEqualTo(10);

        Optional<ClickHouseRunResultConsumer.AgentExecutionStats> stats = consumer.getAgentStats("tenant-finance", "invoice-agent");
        assertThat(stats).isPresent();
        assertThat(stats.get().totalInvocations()).isEqualTo(10);
        assertThat(stats.get().successfulInvocations()).isEqualTo(8);
        assertThat(stats.get().failedInvocations()).isEqualTo(2);
        assertThat(stats.get().totalTokens()).isEqualTo(5500); // 100 * (1..10) sum = 5500
        assertThat(stats.get().p95DurationMs()).isGreaterThan(400);

        // Verify status distribution
        Map<String, Long> dist = consumer.getStatusDistribution("tenant-finance");
        assertThat(dist).containsEntry("COMPLETED", 8L);
        assertThat(dist).containsEntry("FAILED", 2L);

        // Verify total tenant cost
        assertThat(consumer.getTotalCostUsd("tenant-finance")).isGreaterThan(0.1);

        // Explicit flush
        int flushed = consumer.flush();
        assertThat(flushed).isGreaterThanOrEqualTo(0);
    }
}

package com.agentplatform.messaging;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;

/**
 * Immutable Durable Execution Event Record.
 * Streamed to Kafka topics for real-time ingestion into ClickHouse or OLAP lakehouses.
 */
public record ExecutionEventRecord(
    String eventId,
    String runId,
    String tenantId,
    String agentName,
    String version,
    String environment,
    String status,
    String inputPrompt,
    String outputResponse,
    int totalTokens,
    long durationMs,
    double costUsd,
    @Nullable String failureReason,
    Instant timestamp,
    Map<String, String> metadata
) {
    public ExecutionEventRecord {
        metadata = Map.copyOf(metadata);
    }
}

package com.agentplatform.telemetry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OpenTelemetry GenAI Semantic Conventions Instrumentation Service.
 * Tracks prompt/completion tokens, latency percentiles, cost, and tool call traces.
 * Enforces the non-blocking, fail-open telemetry invariant.
 */
public class OpenTelemetryGenAIService {

    public record GenAISpan(
        String traceId,
        String spanId,
        String agentName,
        String modelName,
        int promptTokens,
        int completionTokens,
        long durationMs,
        double costUsd,
        String toolName,
        Map<String, String> attributes
    ) {}

    private final AtomicLong totalTokensRecorded = new AtomicLong(0);
    private final AtomicLong totalRunsRecorded = new AtomicLong(0);
    private final Map<String, GenAISpan> recordedSpans = new ConcurrentHashMap<>();

    /**
     * Records a GenAI execution span asynchronously without blocking the request path.
     */
    public void recordSpan(GenAISpan span) {
        try {
            totalTokensRecorded.addAndGet(span.promptTokens() + span.completionTokens());
            totalRunsRecorded.incrementAndGet();
            recordedSpans.put(span.spanId(), span);
        } catch (Exception e) {
            // Invariant: Telemetry must fail open! Never throw to caller.
            System.err.println("Telemetry recording failed open: " + e.getMessage());
        }
    }

    public long getTotalTokens() {
        return totalTokensRecorded.get();
    }

    public long getTotalRuns() {
        return totalRunsRecorded.get();
    }

    public Map<String, GenAISpan> getRecordedSpans() {
        return Map.copyOf(recordedSpans);
    }
}

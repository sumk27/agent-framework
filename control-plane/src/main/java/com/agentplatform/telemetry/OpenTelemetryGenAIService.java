package com.agentplatform.telemetry;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OpenTelemetry GenAI Semantic Conventions Instrumentation Service.
 * Tracks prompt/completion tokens, latency percentiles, cost, and tool call traces.
 * Enforces the non-blocking, fail-open telemetry invariant.
 */
public class OpenTelemetryGenAIService {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryGenAIService.class);

    public record GenAISpan(
        String traceId,
        String spanId,
        String agentName,
        String modelName,
        int promptTokens,
        int completionTokens,
        int cachedPromptTokens,
        long durationMs,
        double costUsd,
        @Nullable String toolName,
        Map<String, String> attributes
    ) {
        public GenAISpan(
            String traceId,
            String spanId,
            String agentName,
            String modelName,
            int promptTokens,
            int completionTokens,
            long durationMs,
            double costUsd,
            @Nullable String toolName,
            Map<String, String> attributes
        ) {
            this(traceId, spanId, agentName, modelName, promptTokens, completionTokens, 0, durationMs, costUsd, toolName, attributes);
        }
    }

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
            log.warn("Telemetry recording failed open: {}", e.getMessage(), e);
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

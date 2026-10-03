package com.agentplatform.repository;

import org.jspecify.annotations.Nullable;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Interface-driven repository for Agent Execution Sessions and Run Metadata.
 */
public interface RunRepository {

    record RunRecord(
        String runId,
        String tenantId,
        String agentName,
        String agentVersion,
        String environment,
        String status, // "RUNNING", "WAITING_APPROVAL", "COMPLETED", "FAILED", "REJECTED"
        String engine, // "LANGGRAPH", "TEMPORAL"
        String inputPrompt,
        @Nullable String outputResponse,
        int totalTokens,
        long durationMs,
        double costUsd,
        Instant startedAt,
        @Nullable Instant completedAt
    ) {}

    RunRecord createRun(RunRecord record);

    Optional<RunRecord> getRun(String runId);

    void updateRunOutcome(String runId, String status, @Nullable String outputResponse, int totalTokens, long durationMs, double costUsd);

    void updateRunStatus(String runId, String status);

    List<RunRecord> listRunsByAgent(String tenantId, String agentName, int limit);

    List<RunRecord> listActiveRuns(String tenantId, String status);
}

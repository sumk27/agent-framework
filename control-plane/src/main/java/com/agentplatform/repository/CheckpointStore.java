package com.agentplatform.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Interface-driven repository for Step Execution Checkpoints.
 */
public interface CheckpointStore {

    record StepCheckpoint(
        String runId,
        int stepNumber,
        String nodeName,
        String stateSnapshotJson,
        String toolCallsJson,
        Instant createdAt
    ) {}

    void appendCheckpoint(StepCheckpoint checkpoint);

    List<StepCheckpoint> getCheckpoints(String runId);

    Optional<StepCheckpoint> getLatestCheckpoint(String runId);
}

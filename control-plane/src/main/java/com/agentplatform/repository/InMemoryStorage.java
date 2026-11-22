package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import org.jspecify.annotations.Nullable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory / Dev repository implementation for AgentSpecs, Runs, and Checkpoints.
 * Enables instant zero-dependency testing and rapid local development.
 */
public class InMemoryStorage implements PlatformStorage {

    // (tenantId, agentName, version) -> AgentSpec
    private final Map<String, AgentSpec> specStore = new ConcurrentHashMap<>();
    // runId -> RunRecord
    private final Map<String, RunRecord> runStore = new ConcurrentHashMap<>();
    // runId -> List<StepCheckpoint>
    private final Map<String, List<StepCheckpoint>> checkpointStore = new ConcurrentHashMap<>();

    private String specKey(String tenantId, String agentName, String version) {
        return tenantId + "#" + agentName + "#" + version;
    }

    // --- AgentRepository ---

    @Override
    public Optional<AgentSpec> getSpec(String tenantId, String agentName, String version) {
        return Optional.ofNullable(specStore.get(specKey(tenantId, agentName, version)));
    }

    @Override
    public List<AgentSpec> listVersions(String tenantId, String agentName) {
        String prefix = tenantId + "#" + agentName + "#";
        return specStore.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .sorted(Comparator.comparing((AgentSpec s) -> s.metadata().version()).reversed())
            .toList();
    }

    @Override
    public List<AgentSpec> listActiveByEnvironment(String tenantId, String environment) {
        return specStore.values().stream()
            .filter(s -> environment.equalsIgnoreCase(s.metadata().environment()))
            .toList();
    }

    @Override
    public List<AgentSpec> listAllSpecs(String tenantId) {
        String prefix = tenantId + "#";
        return specStore.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .toList();
    }

    @Override
    public AgentSpec saveSpec(String tenantId, AgentSpec spec) {
        specStore.put(specKey(tenantId, spec.metadata().name(), spec.metadata().version()), spec);
        return spec;
    }

    @Override
    public void updateStatus(String tenantId, String agentName, String version, String status) {
        // Status tracking
    }

    // --- RunRepository ---

    @Override
    public RunRecord createRun(RunRecord record) {
        runStore.put(record.runId(), record);
        return record;
    }

    @Override
    public Optional<RunRecord> getRun(String runId) {
        return Optional.ofNullable(runStore.get(runId));
    }

    @Override
    public void updateRunOutcome(String runId, String status, @Nullable String outputResponse, int totalTokens, long durationMs, double costUsd) {
        RunRecord existing = runStore.get(runId);
        if (existing != null) {
            runStore.put(runId, new RunRecord(
                existing.runId(), existing.tenantId(), existing.agentName(), existing.agentVersion(),
                existing.environment(), status, existing.engine(), existing.inputPrompt(),
                outputResponse, totalTokens, durationMs, costUsd, existing.startedAt(), Instant.now()
            ));
        }
    }

    @Override
    public void updateRunStatus(String runId, String status) {
        RunRecord existing = runStore.get(runId);
        if (existing != null) {
            Instant completed = ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status))
                ? Instant.now() : existing.completedAt();
            runStore.put(runId, new RunRecord(
                existing.runId(), existing.tenantId(), existing.agentName(), existing.agentVersion(),
                existing.environment(), status, existing.engine(), existing.inputPrompt(),
                existing.outputResponse(), existing.totalTokens(), existing.durationMs(),
                existing.costUsd(), existing.startedAt(), completed
            ));
        }
    }

    @Override
    public List<RunRecord> listRunsByAgent(String tenantId, String agentName, int limit) {
        return runStore.values().stream()
            .filter(r -> tenantId.equals(r.tenantId()) && agentName.equals(r.agentName()))
            .sorted(Comparator.comparing(RunRecord::startedAt).reversed())
            .limit(limit)
            .toList();
    }

    @Override
    public List<RunRecord> listActiveRuns(String tenantId, String status) {
        return runStore.values().stream()
            .filter(r -> tenantId.equals(r.tenantId()) && status.equalsIgnoreCase(r.status()))
            .toList();
    }

    // --- CheckpointStore ---

    @Override
    public void appendCheckpoint(StepCheckpoint checkpoint) {
        checkpointStore.computeIfAbsent(checkpoint.runId(), k -> new ArrayList<>()).add(checkpoint);
    }

    @Override
    public List<StepCheckpoint> getCheckpoints(String runId) {
        return List.copyOf(checkpointStore.getOrDefault(runId, List.of()));
    }

    @Override
    public Optional<StepCheckpoint> getLatestCheckpoint(String runId) {
        List<StepCheckpoint> list = checkpointStore.get(runId);
        if (list == null || list.isEmpty()) return Optional.empty();
        return Optional.of(list.get(list.size() - 1));
    }
}

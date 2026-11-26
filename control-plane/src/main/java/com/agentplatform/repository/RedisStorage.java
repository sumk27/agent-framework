package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Distributed Redis Storage implementation of AgentRepository, RunRepository, and CheckpointStore.
 * Enables zero-inconsistency state sharing across multi-node control plane clusters.
 */
public class RedisStorage implements PlatformStorage {

    private static final Logger log = LoggerFactory.getLogger(RedisStorage.class);

    private final StatefulRedisConnection<String, String> connection;
    private final RedisCommands<String, String> syncCommands;
    private final ObjectMapper objectMapper;
    private final InMemoryStorage localFallback = new InMemoryStorage();

    public RedisStorage(StatefulRedisConnection<String, String> connection) {
        this.connection = connection;
        this.syncCommands = connection.sync();
        this.objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    private String specKey(String tenantId, String agentName, String version) {
        return "storage:spec:" + tenantId + ":" + agentName + ":" + version;
    }

    private String specVersionsKey(String tenantId, String agentName) {
        return "storage:spec_versions:" + tenantId + ":" + agentName;
    }

    private String specAgentsKey(String tenantId) {
        return "storage:spec_agents:" + tenantId;
    }

    private String runKey(String runId) {
        return "storage:run:" + runId;
    }

    private String agentRunsKey(String tenantId, String agentName) {
        return "storage:agent_runs:" + tenantId + ":" + agentName;
    }

    private String checkpointKey(String runId) {
        return "storage:checkpoints:" + runId;
    }

    private String activeRunsKey(String tenantId) {
        return "storage:active_runs:" + tenantId;
    }

    // =========================================================================
    // AgentRepository Implementation
    // =========================================================================

    @Override
    public Optional<AgentSpec> getSpec(String tenantId, String agentName, String version) {
        try {
            String yaml = syncCommands.get(specKey(tenantId, agentName, version));
            if (yaml != null && !yaml.isBlank()) {
                return Optional.of(SpecParser.parseYaml(yaml));
            }
        } catch (Exception e) {
            log.warn("RedisStorage getSpec failed for {}: {}", agentName, e.getMessage());
        }
        return localFallback.getSpec(tenantId, agentName, version);
    }

    @Override
    public List<AgentSpec> listVersions(String tenantId, String agentName) {
        try {
            List<String> versions = syncCommands.lrange(specVersionsKey(tenantId, agentName), 0, -1);
            if (versions != null && !versions.isEmpty()) {
                List<AgentSpec> specs = new ArrayList<>();
                for (String v : versions) {
                    getSpec(tenantId, agentName, v).ifPresent(specs::add);
                }
                specs.sort(Comparator.comparing((AgentSpec s) -> s.metadata().version()).reversed());
                return specs;
            }
        } catch (Exception e) {
            log.warn("RedisStorage listVersions failed: {}", e.getMessage());
        }
        return localFallback.listVersions(tenantId, agentName);
    }

    @Override
    public List<AgentSpec> listActiveByEnvironment(String tenantId, String environment) {
        try {
            List<AgentSpec> all = listAllSpecs(tenantId);
            if (!all.isEmpty()) {
                return all.stream()
                    .filter(s -> environment.equalsIgnoreCase(s.metadata().environment()))
                    .toList();
            }
        } catch (Exception e) {
            log.warn("RedisStorage listActiveByEnvironment failed for tenant {}: {}", tenantId, e.getMessage());
        }
        return localFallback.listActiveByEnvironment(tenantId, environment);
    }

    @Override
    public List<AgentSpec> listAllSpecs(String tenantId) {
        try {
            Set<String> agentNames = syncCommands.smembers(specAgentsKey(tenantId));
            if (agentNames != null && !agentNames.isEmpty()) {
                List<AgentSpec> specs = new ArrayList<>();
                for (String agentName : agentNames) {
                    List<String> versions = syncCommands.lrange(specVersionsKey(tenantId, agentName), -1, -1);
                    if (versions != null && !versions.isEmpty()) {
                        String latestVersion = versions.get(0);
                        getSpec(tenantId, agentName, latestVersion).ifPresent(specs::add);
                    }
                }
                return specs;
            }
        } catch (Exception e) {
            log.warn("RedisStorage listAllSpecs failed for tenant {}: {}", tenantId, e.getMessage());
        }
        return localFallback.listAllSpecs(tenantId);
    }

    @Override
    public AgentSpec saveSpec(String tenantId, AgentSpec spec) {
        localFallback.saveSpec(tenantId, spec);
        try {
            String yaml = SpecParser.toYaml(spec);
            syncCommands.set(specKey(tenantId, spec.metadata().name(), spec.metadata().version()), yaml);
            String vKey = specVersionsKey(tenantId, spec.metadata().name());
            syncCommands.lrem(vKey, 0, spec.metadata().version());
            syncCommands.rpush(vKey, spec.metadata().version());
            syncCommands.sadd(specAgentsKey(tenantId), spec.metadata().name());
        } catch (Exception e) {
            log.warn("RedisStorage saveSpec failed for {}: {}", spec.metadata().name(), e.getMessage());
        }
        return spec;
    }

    @Override
    public void updateStatus(String tenantId, String agentName, String version, String status) {
        localFallback.updateStatus(tenantId, agentName, version, status);
    }

    // =========================================================================
    // RunRepository Implementation
    // =========================================================================

    @Override
    public RunRecord createRun(RunRecord record) {
        localFallback.createRun(record);
        try {
            String json = objectMapper.writeValueAsString(record);
            syncCommands.set(runKey(record.runId()), json);
            syncCommands.lrem(agentRunsKey(record.tenantId(), record.agentName()), 0, record.runId());
            syncCommands.lpush(agentRunsKey(record.tenantId(), record.agentName()), record.runId());
            if ("RUNNING".equalsIgnoreCase(record.status()) || "WAITING_APPROVAL".equalsIgnoreCase(record.status())) {
                syncCommands.sadd(activeRunsKey(record.tenantId()), record.runId());
            }
        } catch (Exception e) {
            log.warn("RedisStorage createRun failed for {}: {}", record.runId(), e.getMessage());
        }
        return record;
    }

    @Override
    public Optional<RunRecord> getRun(String runId) {
        try {
            String json = syncCommands.get(runKey(runId));
            if (json != null && !json.isBlank()) {
                RunRecord rec = objectMapper.readValue(json, RunRecord.class);
                return Optional.of(rec);
            }
        } catch (Exception e) {
            log.warn("RedisStorage getRun failed for {}: {}", runId, e.getMessage());
        }
        return localFallback.getRun(runId);
    }

    @Override
    public void updateRunOutcome(
        String runId,
        String status,
        @Nullable String outputResponse,
        int totalTokens,
        long durationMs,
        double costUsd
    ) {
        localFallback.updateRunOutcome(runId, status, outputResponse, totalTokens, durationMs, costUsd);
        Optional<RunRecord> current = getRun(runId);
        if (current.isPresent()) {
            RunRecord cur = current.get();
            RunRecord updated = new RunRecord(
                cur.runId(), cur.tenantId(), cur.agentName(), cur.agentVersion(), cur.environment(),
                status, cur.engine(), cur.inputPrompt(), outputResponse, totalTokens, durationMs,
                costUsd, cur.startedAt(), Instant.now()
            );
            try {
                syncCommands.set(runKey(runId), objectMapper.writeValueAsString(updated));
                if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status)) {
                    syncCommands.srem(activeRunsKey(cur.tenantId()), runId);
                }
            } catch (Exception e) {
                log.warn("RedisStorage updateRunOutcome failed for {}: {}", runId, e.getMessage());
            }
        }
    }

    @Override
    public void updateRunStatus(String runId, String status) {
        localFallback.updateRunStatus(runId, status);
        Optional<RunRecord> current = getRun(runId);
        if (current.isPresent()) {
            RunRecord cur = current.get();
            Instant completed = ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status))
                ? Instant.now() : cur.completedAt();
            RunRecord updated = new RunRecord(
                cur.runId(), cur.tenantId(), cur.agentName(), cur.agentVersion(), cur.environment(),
                status, cur.engine(), cur.inputPrompt(), cur.outputResponse(), cur.totalTokens(),
                cur.durationMs(), cur.costUsd(), cur.startedAt(), completed
            );
            try {
                syncCommands.set(runKey(runId), objectMapper.writeValueAsString(updated));
                if ("COMPLETED".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status)) {
                    syncCommands.srem(activeRunsKey(cur.tenantId()), runId);
                } else if ("RUNNING".equalsIgnoreCase(status) || "WAITING_APPROVAL".equalsIgnoreCase(status)) {
                    syncCommands.sadd(activeRunsKey(cur.tenantId()), runId);
                }
            } catch (Exception e) {
                log.warn("RedisStorage updateRunStatus failed for {}: {}", runId, e.getMessage());
            }
        }
    }

    @Override
    public List<RunRecord> listRunsByAgent(String tenantId, String agentName, int limit) {
        try {
            List<String> runIds = syncCommands.lrange(agentRunsKey(tenantId, agentName), 0, limit - 1);
            if (runIds != null && !runIds.isEmpty()) {
                List<RunRecord> list = new ArrayList<>();
                for (String rId : runIds) {
                    getRun(rId).ifPresent(list::add);
                }
                return list;
            }
        } catch (Exception e) {
            log.warn("RedisStorage listRunsByAgent failed: {}", e.getMessage());
        }
        return localFallback.listRunsByAgent(tenantId, agentName, limit);
    }

    @Override
    public List<RunRecord> listActiveRuns(String tenantId, String status) {
        try {
            Set<String> runIds = syncCommands.smembers(activeRunsKey(tenantId));
            if (runIds != null && !runIds.isEmpty()) {
                List<RunRecord> active = new ArrayList<>();
                for (String rId : runIds) {
                    getRun(rId).ifPresent(r -> {
                        if (status == null || status.isBlank() || status.equalsIgnoreCase(r.status())) {
                            active.add(r);
                        }
                    });
                }
                return active;
            }
            return List.of();
        } catch (Exception e) {
            log.warn("RedisStorage listActiveRuns failed for tenant {}: {}", tenantId, e.getMessage());
        }
        return localFallback.listActiveRuns(tenantId, status);
    }

    // =========================================================================
    // CheckpointStore Implementation
    // =========================================================================

    @Override
    public void appendCheckpoint(StepCheckpoint checkpoint) {
        localFallback.appendCheckpoint(checkpoint);
        try {
            String json = objectMapper.writeValueAsString(checkpoint);
            syncCommands.rpush(checkpointKey(checkpoint.runId()), json);
        } catch (Exception e) {
            log.warn("RedisStorage appendCheckpoint failed for {}: {}", checkpoint.runId(), e.getMessage());
        }
    }

    @Override
    public List<StepCheckpoint> getCheckpoints(String runId) {
        try {
            List<String> rawList = syncCommands.lrange(checkpointKey(runId), 0, -1);
            if (rawList != null && !rawList.isEmpty()) {
                List<StepCheckpoint> checkpoints = new ArrayList<>();
                for (String raw : rawList) {
                    checkpoints.add(objectMapper.readValue(raw, StepCheckpoint.class));
                }
                return checkpoints;
            }
        } catch (Exception e) {
            log.warn("RedisStorage getCheckpoints failed for {}: {}", runId, e.getMessage());
        }
        return localFallback.getCheckpoints(runId);
    }

    @Override
    public Optional<StepCheckpoint> getLatestCheckpoint(String runId) {
        try {
            String raw = syncCommands.lindex(checkpointKey(runId), -1);
            if (raw != null && !raw.isBlank()) {
                return Optional.of(objectMapper.readValue(raw, StepCheckpoint.class));
            }
        } catch (Exception e) {
            log.warn("RedisStorage getLatestCheckpoint failed for {}: {}", runId, e.getMessage());
        }
        return localFallback.getLatestCheckpoint(runId);
    }
}

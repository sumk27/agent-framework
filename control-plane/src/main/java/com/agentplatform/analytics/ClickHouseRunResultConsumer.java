package com.agentplatform.analytics;

import com.agentplatform.messaging.AgentSnapshotRecord;
import com.agentplatform.messaging.ExecutionEventRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

/**
 * ClickHouse / OLAP Analytics Ingestion Consumer.
 *
 * Consumes durable execution event records published to Kafka topic 'agent-run-results-v1',
 * batches telemetry records, and flushes them into ClickHouse MergeTree tables:
 *
 * <pre>
 * CREATE TABLE IF NOT EXISTS agent_execution_metrics (
 *     event_id UUID,
 *     run_id String,
 *     tenant_id LowCardinality(String),
 *     agent_name LowCardinality(String),
 *     version LowCardinality(String),
 *     environment LowCardinality(String),
 *     status LowCardinality(String),
 *     total_tokens UInt32,
 *     duration_ms UInt64,
 *     cost_usd Float64,
 *     failure_reason Nullable(String),
 *     timestamp DateTime64(3, 'UTC'),
 *     metadata Map(String, String)
 * ) ENGINE = MergeTree()
 * PARTITION BY toYYYYMM(timestamp)
 * ORDER BY (tenant_id, agent_name, timestamp, run_id);
 * </pre>
 *
 * Also maintains an in-memory materialized cache for sub-millisecond OLAP querying
 * across latency percentiles, cost accounting, and error breakdowns.
 */
public class ClickHouseRunResultConsumer {

    private static final Logger log = LoggerFactory.getLogger(ClickHouseRunResultConsumer.class);

    public record AgentExecutionStats(
        String agentName,
        long totalInvocations,
        long successfulInvocations,
        long failedInvocations,
        long totalTokens,
        double totalCostUsd,
        double avgDurationMs,
        double p95DurationMs,
        double p99DurationMs
    ) {}

    private final String clickHouseUrl;
    private final String tableName;
    private final int batchFlushThreshold;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    private final List<ExecutionEventRecord> pendingBatch = new ArrayList<>();
    private final List<AgentSnapshotRecord> pendingSnapshots = new ArrayList<>();
    private final ReentrantLock flushLock = new ReentrantLock();

    private static final int MAX_BUFFERED_RECORDS = 5000;
    private static final int MAX_BUFFERED_SNAPSHOTS = 1000;

    // Materialized in-memory OLAP table for rapid query serving (bounded to prevent heap exhaustion)
    private final ConcurrentLinkedDeque<ExecutionEventRecord> ingestedRecords = new ConcurrentLinkedDeque<>();
    private final ConcurrentLinkedDeque<AgentSnapshotRecord> ingestedSnapshots = new ConcurrentLinkedDeque<>();
    private final Map<String, ConcurrentLinkedDeque<ExecutionEventRecord>> tenantAgentIndex = new ConcurrentHashMap<>();

    public ClickHouseRunResultConsumer() {
        this("http://localhost:8123", "agent_execution_metrics", 100);
    }

    public ClickHouseRunResultConsumer(String clickHouseUrl, String tableName, int batchFlushThreshold) {
        this(
            clickHouseUrl,
            tableName,
            batchFlushThreshold,
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(),
            createDefaultObjectMapper()
        );
    }

    private static ObjectMapper createDefaultObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        mapper.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    public ClickHouseRunResultConsumer(
        String clickHouseUrl,
        String tableName,
        int batchFlushThreshold,
        HttpClient httpClient,
        ObjectMapper objectMapper
    ) {
        this.clickHouseUrl = clickHouseUrl.replaceAll("/+$", "");
        this.tableName = tableName;
        this.batchFlushThreshold = batchFlushThreshold;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        initTables();
    }

    /**
     * Executes automatic DDL schema initialization on ClickHouse startup.
     */
    public void initTables() {
        try {
            String createSnapshotsTable = "CREATE TABLE IF NOT EXISTS agent_version_snapshots (" +
                "snapshotId String, tenantId String, agentName String, version String, " +
                "baseVersion Nullable(String), commitSha String, promotedBy String, " +
                "timestamp DateTime64(3), yamlSpec String, ownerGroup String, " +
                "allowedGroups Array(String), classification String" +
                ") ENGINE = MergeTree() ORDER BY (tenantId, agentName, version, timestamp)";
            executeDdl(createSnapshotsTable);

            String createMetricsTable = "CREATE TABLE IF NOT EXISTS " + tableName + " (" +
                "eventId String, tenantId String, agentName String, runId String, " +
                "status String, timestamp DateTime64(3), durationMs UInt64, " +
                "totalTokens UInt64, promptTokens UInt64, completionTokens UInt64, " +
                "costUsd Float64, model String, provider String, toolCount UInt32" +
                ") ENGINE = MergeTree() ORDER BY (tenantId, agentName, timestamp)";
            executeDdl(createMetricsTable);
            log.info("Initialized ClickHouse DDL tables 'agent_version_snapshots' and '{}'", tableName);
        } catch (Exception e) {
            log.debug("ClickHouse auto-DDL deferred (cluster offline or starting): {}", e.getMessage());
        }
    }

    private void executeDdl(String ddl) {
        try {
            String queryUrl = clickHouseUrl + "/?query=" + java.net.URLEncoder.encode(ddl, java.nio.charset.StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(queryUrl))
                .header("Content-Type", "text/plain")
                .timeout(Duration.ofSeconds(3))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
            httpClient.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
        }
    }

    /**
     * Ingests a raw JSON execution event message received from Kafka topic.
     */
    public void consumeMessage(String messageJson) {
        try {
            ExecutionEventRecord record = objectMapper.readValue(messageJson, ExecutionEventRecord.class);
            consumeRecord(record);
        } catch (Exception e) {
            log.warn("Failed to parse Kafka execution event message: {}", e.getMessage());
        }
    }

    /**
     * Ingests a typed ExecutionEventRecord.
     */
    public void consumeRecord(ExecutionEventRecord record) {
        ingestedRecords.add(record);
        while (ingestedRecords.size() > MAX_BUFFERED_RECORDS) {
            ingestedRecords.pollFirst();
        }
        String indexKey = record.tenantId() + ":" + record.agentName();
        ConcurrentLinkedDeque<ExecutionEventRecord> agentRecords = tenantAgentIndex.computeIfAbsent(indexKey, k -> new ConcurrentLinkedDeque<>());
        agentRecords.add(record);
        while (agentRecords.size() > MAX_BUFFERED_RECORDS) {
            agentRecords.pollFirst();
        }

        flushLock.lock();
        try {
            pendingBatch.add(record);
            if (pendingBatch.size() >= batchFlushThreshold) {
                flushBatchInternal();
            }
        } finally {
            flushLock.unlock();
        }
    }

    /**
     * Explicitly flushes any pending buffered events to ClickHouse.
     */
    public int flush() {
        flushLock.lock();
        try {
            return flushBatchInternal();
        } finally {
            flushLock.unlock();
        }
    }

    private int flushBatchInternal() {
        if (pendingBatch.isEmpty()) {
            return 0;
        }

        int count = pendingBatch.size();
        StringBuilder jsonEachRow = new StringBuilder();
        try {
            for (ExecutionEventRecord rec : pendingBatch) {
                jsonEachRow.append(objectMapper.writeValueAsString(rec)).append("\n");
            }

            // HTTP POST to ClickHouse
            String queryUrl = clickHouseUrl + "/?query=INSERT+INTO+" + tableName + "+FORMAT+JSONEachRow";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(queryUrl))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(jsonEachRow.toString()))
                .build();

            try {
                HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    log.debug("Successfully flushed {} execution event records to ClickHouse table {}", count, tableName);
                } else {
                    log.debug("ClickHouse HTTP returned status {}: {}", resp.statusCode(), resp.body());
                }
            } catch (Exception e) {
                log.debug("ClickHouse unreachable at {} - retained in local OLAP index: {}", clickHouseUrl, e.getMessage());
            }

            pendingBatch.clear();
            return count;
        } catch (Exception e) {
            log.warn("Failed to serialize batch for ClickHouse flush: {}", e.getMessage());
            pendingBatch.clear();
            return 0;
        }
    }

    /**
     * Calculates consolidated execution analytics and latency percentiles for an agent.
     */
    public Optional<AgentExecutionStats> getAgentStats(String tenantId, String agentName) {
        String indexKey = tenantId + ":" + agentName;
        ConcurrentLinkedDeque<ExecutionEventRecord> list = tenantAgentIndex.get(indexKey);
        if (list == null || list.isEmpty()) {
            return Optional.empty();
        }

        long total = list.size();
        long success = 0;
        long failed = 0;
        long totalTokens = 0;
        double totalCost = 0.0;
        List<Long> durations = new ArrayList<>();

        for (ExecutionEventRecord rec : list) {
            if ("COMPLETED".equalsIgnoreCase(rec.status())) {
                success++;
            } else if ("FAILED".equalsIgnoreCase(rec.status()) || "REJECTED".equalsIgnoreCase(rec.status())) {
                failed++;
            }
            totalTokens += rec.totalTokens();
            totalCost += rec.costUsd();
            durations.add(rec.durationMs());
        }

        durations.sort(Long::compare);
        double avgDur = durations.stream().mapToLong(Long::longValue).average().orElse(0.0);
        double p95 = getPercentile(durations, 0.95);
        double p99 = getPercentile(durations, 0.99);

        return Optional.of(new AgentExecutionStats(
            agentName, total, success, failed, totalTokens, totalCost, avgDur, p95, p99
        ));
    }

    private double getPercentile(List<Long> sortedList, double percentile) {
        if (sortedList.isEmpty()) return 0.0;
        int idx = (int) Math.ceil(percentile * sortedList.size()) - 1;
        idx = Math.max(0, Math.min(idx, sortedList.size() - 1));
        return sortedList.get(idx);
    }

    /**
     * Returns total cost accrued across all agents for a tenant.
     */
    public double getTotalCostUsd(String tenantId) {
        return ingestedRecords.stream()
            .filter(r -> r.tenantId().equals(tenantId))
            .mapToDouble(ExecutionEventRecord::costUsd)
            .sum();
    }

    /**
     * Returns the distribution of run execution statuses for a tenant.
     */
    public Map<String, Long> getStatusDistribution(String tenantId) {
        Map<String, Long> counts = new HashMap<>();
        for (ExecutionEventRecord rec : ingestedRecords) {
            if (rec.tenantId().equals(tenantId)) {
                counts.put(rec.status(), counts.getOrDefault(rec.status(), 0L) + 1L);
            }
        }
        return counts;
    }

    public int getIngestedCount() {
        return ingestedRecords.size();
    }

    /**
     * Ingests an immutable AgentSnapshotRecord produced upon deployment / prod promotion.
     */
    public void consumeAgentSnapshot(AgentSnapshotRecord snapshot) {
        ingestedSnapshots.add(snapshot);
        while (ingestedSnapshots.size() > MAX_BUFFERED_SNAPSHOTS) {
            ingestedSnapshots.pollFirst();
        }
        flushLock.lock();
        try {
            pendingSnapshots.add(snapshot);
            if (pendingSnapshots.size() >= batchFlushThreshold) {
                flushSnapshotsInternal();
            }
        } finally {
            flushLock.unlock();
        }
    }

    private int flushSnapshotsInternal() {
        if (pendingSnapshots.isEmpty()) {
            return 0;
        }
        int count = pendingSnapshots.size();
        StringBuilder jsonEachRow = new StringBuilder();
        try {
            for (AgentSnapshotRecord snap : pendingSnapshots) {
                jsonEachRow.append(objectMapper.writeValueAsString(snap)).append("\n");
            }
            String queryUrl = clickHouseUrl + "/?query=INSERT+INTO+agent_version_snapshots+FORMAT+JSONEachRow";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(queryUrl))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(jsonEachRow.toString()))
                .build();
            try {
                HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    log.debug("Flushed {} agent snapshots to ClickHouse", count);
                }
            } catch (Exception e) {
                log.debug("ClickHouse unreachable - snapshot stored in memory: {}", e.getMessage());
            }
            pendingSnapshots.clear();
            return count;
        } catch (Exception e) {
            log.warn("Failed to serialize agent snapshot batch: {}", e.getMessage());
            pendingSnapshots.clear();
            return 0;
        }
    }

    /**
     * Row-Level RBAC filtered query for Agent Version Snapshots.
     * Ensures an operator with no access to a certain agent cannot view that row.
     */
    public List<AgentSnapshotRecord> querySnapshotsWithRbac(
        String tenantId,
        com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal caller,
        @Nullable String agentNameFilter
    ) {
        return ingestedSnapshots.stream()
            .filter(s -> s.tenantId().equalsIgnoreCase(tenantId))
            .filter(s -> agentNameFilter == null || s.agentName().equalsIgnoreCase(agentNameFilter))
            .filter(s -> {
                if (caller.isSystemAdmin()) {
                    return true;
                }
                if ("PUBLIC".equalsIgnoreCase(s.classification())) {
                    return true;
                }
                if (caller.groups().contains(s.ownerGroup())) {
                    return true;
                }
                return s.allowedGroups().stream().anyMatch(caller.groups()::contains);
            })
            .toList();
    }

    public Optional<AgentSnapshotRecord> getLatestSnapshot(String agentName) {
        return ingestedSnapshots.stream()
            .filter(s -> s.agentName().equalsIgnoreCase(agentName))
            .reduce((first, second) -> second);
    }

    public int getIngestedSnapshotCount() {
        return ingestedSnapshots.size();
    }
}

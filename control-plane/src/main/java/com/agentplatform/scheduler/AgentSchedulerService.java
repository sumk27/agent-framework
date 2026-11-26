package com.agentplatform.scheduler;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.ScheduleConfig;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Autonomous Cron Scheduler Service.
 * Manages recurring, time-based agent executions across the distributed cluster.
 * Enforces distributed single-flight CAS locks via ClusterConfigStore to prevent
 * duplicate multi-node triggers, calculates next execution timestamps via CronExpression,
 * and tracks execution telemetry.
 */
public class AgentSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(AgentSchedulerService.class);

    public record ScheduledAgentJob(
        String agentName,
        boolean enabled,
        String cron,
        String timezone,
        @Nullable String defaultPrompt,
        @Nullable Instant lastTriggeredAt,
        @Nullable Instant nextTriggerAt,
        int totalTriggers,
        String lastStatus
    ) {}

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final ClusterConfigStore configStore;
    private final RunRepository runRepo;
    private final com.agentplatform.orchestration.workflow.TemporalClientProvider temporalProvider;

    private final Map<String, ScheduledAgentJob> localJobRegistry = new ConcurrentHashMap<>();

    public AgentSchedulerService(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        ClusterConfigStore configStore,
        RunRepository runRepo,
        com.agentplatform.orchestration.workflow.TemporalClientProvider temporalProvider
    ) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.configStore = configStore;
        this.runRepo = runRepo;
        this.temporalProvider = temporalProvider;
    }

    /**
     * Registers or updates an autonomous cron schedule for an agent.
     */
    public ScheduledAgentJob registerSchedule(String agentName, ScheduleConfig schedule) {
        Instant next = calculateNextTrigger(schedule.cron(), schedule.timezone(), Instant.now());
        ScheduledAgentJob job = new ScheduledAgentJob(
            agentName,
            schedule.enabled(),
            schedule.cron(),
            schedule.timezone(),
            schedule.defaultPrompt(),
            null,
            next,
            0,
            "INITIALIZED"
        );
        localJobRegistry.put(agentName, job);

        // Propagate to distributed config store
        configStore.set("schedule:" + agentName,
            schedule.enabled() + "|" + schedule.cron() + "|" + schedule.timezone() + "|" + (schedule.defaultPrompt() != null ? schedule.defaultPrompt() : ""));

        log.info("Registered autonomous schedule for agent '{}': cron='{}', next={}", agentName, schedule.cron(), next);
        return job;
    }

    /**
     * Retrieves active schedule telemetry for an agent.
     */
    public Optional<ScheduledAgentJob> getSchedule(String agentName) {
        ScheduledAgentJob job = localJobRegistry.get(agentName);
        if (job != null) {
            Instant next = calculateNextTrigger(job.cron(), job.timezone(), Instant.now());
            job = new ScheduledAgentJob(
                job.agentName(), job.enabled(), job.cron(), job.timezone(),
                job.defaultPrompt(), job.lastTriggeredAt(), next, job.totalTriggers(), job.lastStatus()
            );
            localJobRegistry.put(agentName, job);
            return Optional.of(job);
        }

        Optional<String> cfg = configStore.get("schedule:" + agentName);
        if (cfg.isPresent()) {
            String[] parts = cfg.get().split("\\|", 4);
            boolean enabled = Boolean.parseBoolean(parts[0]);
            String cron = parts.length > 1 ? parts[1] : "";
            String tz = parts.length > 2 ? parts[2] : "UTC";
            String prompt = parts.length > 3 && !parts[3].isBlank() ? parts[3] : null;
            Instant next = calculateNextTrigger(cron, tz, Instant.now());
            ScheduledAgentJob loaded = new ScheduledAgentJob(
                agentName, enabled, cron, tz, prompt, null, next, 0, "LOADED"
            );
            localJobRegistry.put(agentName, loaded);
            return Optional.of(loaded);
        }
        return Optional.empty();
    }

    /**
     * Triggers a scheduled execution run with distributed CAS single-flight locking.
     */
    public Optional<String> triggerScheduledExecution(String agentName) {
        Instant now = Instant.now();
        String lockKey = "sched_lock:" + agentName + ":" + (now.toEpochMilli() / 10_000); // 10-second window lock
        boolean acquired = configStore.compareAndSet(lockKey, null, "LOCKED");
        if (!acquired) {
            log.info("Scheduled execution for agent '{}' already acquired by another cluster node.", agentName);
            return Optional.empty();
        }

        String runId = "sched_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        ScheduledAgentJob currentJob = localJobRegistry.get(agentName);

        String prompt = (currentJob != null && currentJob.defaultPrompt() != null)
            ? currentJob.defaultPrompt()
            : "Scheduled recurring run for agent " + agentName;

        String version = gitopsService.getProdHead(agentName)
            .map(GitOpsSyncService.ProdHead::currentVersion)
            .orElse("1.0.0");

        RunRepository.RunRecord record = new RunRepository.RunRecord(
            runId, "default-tenant", agentName, version, "prod",
            "RUNNING", "TEMPORAL_CRON", prompt, null, 0, 0, 0.0, now, null
        );
        runRepo.createRun(record);

        if (temporalProvider.isConnected()) {
            try {
                io.temporal.client.WorkflowOptions options = io.temporal.client.WorkflowOptions.newBuilder()
                    .setWorkflowId("agent-sched-" + runId)
                    .setTaskQueue(com.agentplatform.orchestration.workflow.TemporalClientProvider.TASK_QUEUE)
                    .build();
                com.agentplatform.orchestration.workflow.AgentWorkflow workflow =
                    temporalProvider.client().newWorkflowStub(com.agentplatform.orchestration.workflow.AgentWorkflow.class, options);
                io.temporal.client.WorkflowClient.start(
                    workflow::runAgent,
                    runId, agentName, prompt, "prod", "scheduler",
                    com.agentplatform.orchestration.workflow.AgentWorkflow.ExecutionContext.root()
                );
            } catch (Exception e) {
                log.warn("Failed to dispatch scheduled run to Temporal: {}", e.getMessage());
            }
        }

        // Update in-memory job stats
        int count = currentJob != null ? currentJob.totalTriggers() + 1 : 1;
        String cron = currentJob != null ? currentJob.cron() : "";
        String tz = currentJob != null ? currentJob.timezone() : "UTC";
        Instant next = calculateNextTrigger(cron, tz, now);

        ScheduledAgentJob updated = new ScheduledAgentJob(
            agentName, true, cron, tz, prompt, now, next, count, "TRIGGERED"
        );
        localJobRegistry.put(agentName, updated);

        log.info("Triggered scheduled run '{}' for agent '{}' (attempt #{})", runId, agentName, count);
        return Optional.of(runId);
    }

    public List<ScheduledAgentJob> listScheduledJobs() {
        return new ArrayList<>(localJobRegistry.values());
    }

    public static @Nullable Instant calculateNextTrigger(String cronExpr, String timezone, Instant fromInstant) {
        if (cronExpr == null || cronExpr.isBlank()) {
            return null;
        }
        try {
            CronExpression expression = CronExpression.parse(cronExpr);
            ZoneId zoneId = ZoneId.of(timezone != null && !timezone.isBlank() ? timezone : "UTC");
            ZonedDateTime zdt = fromInstant.atZone(zoneId);
            ZonedDateTime next = expression.next(zdt);
            return next != null ? next.toInstant() : null;
        } catch (Exception e) {
            log.debug("Could not parse cron expression '{}': {}", cronExpr, e.getMessage());
            return null;
        }
    }
}

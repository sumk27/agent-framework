package com.agentplatform.scheduler;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.spec.model.ScheduleConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AgentSchedulerServiceTest {

    private InMemoryStorage storage;
    private GitOpsSyncService gitopsService;
    private InMemoryClusterConfigStore configStore;
    private AgentSchedulerService scheduler;

    @BeforeEach
    void setUp() {
        storage = new InMemoryStorage();
        configStore = new InMemoryClusterConfigStore();
        gitopsService = new GitOpsSyncService(configStore, null, "default-tenant");
        com.agentplatform.orchestration.workflow.TemporalClientProvider temporalProvider =
            new com.agentplatform.orchestration.workflow.TemporalClientProvider(null, null);

        scheduler = new AgentSchedulerService(storage, gitopsService, configStore, storage, temporalProvider);
    }

    @Test
    void shouldRegisterScheduleAndComputeNextTrigger() {
        ScheduleConfig config = new ScheduleConfig(
            true,
            "0 0 9 * * MON-FRI", // 9 AM Mon-Fri
            "UTC",
            "Generate daily business report",
            3600
        );

        var job = scheduler.registerSchedule("finance-agent", config);

        assertThat(job.agentName()).isEqualTo("finance-agent");
        assertThat(job.enabled()).isTrue();
        assertThat(job.cron()).isEqualTo("0 0 9 * * MON-FRI");
        assertThat(job.nextTriggerAt()).isNotNull();
        assertThat(job.nextTriggerAt()).isAfter(Instant.now());

        // Verify loaded from store
        var fetched = scheduler.getSchedule("finance-agent");
        assertThat(fetched).isPresent();
        assertThat(fetched.get().cron()).isEqualTo("0 0 9 * * MON-FRI");
    }

    @Test
    void shouldTriggerScheduledExecutionWithDistributedLocking() {
        ScheduleConfig config = new ScheduleConfig(
            true, "*/5 * * * * *", "UTC", "Run recurring check", 60
        );
        scheduler.registerSchedule("monitoring-agent", config);

        // First trigger acquires lock and succeeds
        Optional<String> runId1 = scheduler.triggerScheduledExecution("monitoring-agent");
        assertThat(runId1).isPresent();
        assertThat(runId1.get()).startsWith("sched_");

        // Immediate second trigger in same window is locked out
        Optional<String> runId2 = scheduler.triggerScheduledExecution("monitoring-agent");
        assertThat(runId2).isEmpty();

        // Verify run record created in repository
        var runRecord = storage.getRun(runId1.get());
        assertThat(runRecord).isPresent();
        assertThat(runRecord.get().agentName()).isEqualTo("monitoring-agent");
        assertThat(runRecord.get().engine()).isEqualTo("TEMPORAL_CRON");
    }

    @Test
    void shouldReturnEmptyForNonExistentSchedule() {
        assertThat(scheduler.getSchedule("unknown-agent")).isEmpty();
    }
}

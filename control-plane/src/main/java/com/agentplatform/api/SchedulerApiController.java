package com.agentplatform.api;

import com.agentplatform.scheduler.AgentSchedulerService;
import com.agentplatform.scheduler.AgentSchedulerService.ScheduledAgentJob;
import com.agentplatform.spec.model.ScheduleConfig;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller dedicated to Agent Cron and Periodic Scheduling operations.
 */
@RestController
@RequestMapping("/v1")
public class SchedulerApiController {

    private final AgentSchedulerService schedulerService;

    public SchedulerApiController(AgentSchedulerService schedulerService) {
        this.schedulerService = schedulerService;
    }

    public record UpdateScheduleRequest(
            boolean enabled,
            String cron,
            @Nullable String timezone,
            @Nullable String defaultPrompt,
            @Nullable Long catchupWindowSeconds) {
    }

    /**
     * Registers or updates an autonomous cron schedule for an agent.
     */
    @PostMapping("/agents/{name}/schedule")
    public ResponseEntity<ScheduledAgentJob> updateSchedule(
            @PathVariable("name") String agentName,
            @RequestBody UpdateScheduleRequest req) {
        ScheduleConfig cfg = new ScheduleConfig(
                req.enabled(),
                req.cron(),
                req.timezone() != null ? req.timezone() : "UTC",
                req.defaultPrompt(),
                req.catchupWindowSeconds() != null ? req.catchupWindowSeconds() : 3600);
        var job = schedulerService.registerSchedule(agentName, cfg);
        return ResponseEntity.ok(job);
    }

    /**
     * Retrieves autonomous schedule telemetry and next trigger timestamp for an agent.
     */
    @GetMapping("/agents/{name}/schedule")
    public ResponseEntity<?> getSchedule(@PathVariable("name") String agentName) {
        var job = schedulerService.getSchedule(agentName);
        if (job.isPresent()) {
            return ResponseEntity.ok(job.get());
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "error", "SCHEDULE_NOT_CONFIGURED",
                "agentName", agentName));
    }

    /**
     * Manually triggers a scheduled autonomous run for an agent.
     */
    @PostMapping("/agents/{name}/schedule/trigger")
    public ResponseEntity<?> triggerSchedule(@PathVariable("name") String agentName) {
        var runIdOpt = schedulerService.triggerScheduledExecution(agentName);
        if (runIdOpt.isPresent()) {
            return ResponseEntity.ok(Map.of(
                    "status", "TRIGGERED",
                    "agentName", agentName,
                    "runId", runIdOpt.get(),
                    "pollUrl", "/v1/runs/" + runIdOpt.get()));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", "TRIGGER_LOCKED_OR_ALREADY_RUNNING",
                "agentName", agentName));
    }
}

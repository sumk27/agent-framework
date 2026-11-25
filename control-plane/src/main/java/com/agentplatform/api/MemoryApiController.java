package com.agentplatform.api;

import com.agentplatform.memory.AgentMemoryStore;
import com.agentplatform.memory.MemoryAccessDeniedException;
import com.agentplatform.memory.MemoryRBACService;
import com.agentplatform.memory.MemoryRecord;
import com.agentplatform.memory.MemorySnapshotRecord;
import com.agentplatform.security.rbac.RBACManager;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Enterprise REST API for Cross-Run Private and Shared Agent Memory.
 * Provides tenant-isolated, RBAC-governed inspection, mutation, and snapshot history.
 */
@RestController
@RequestMapping("/v1/memory")
public class MemoryApiController {

    private final AgentMemoryStore memoryStore;
    private final MemoryRBACService memoryRBAC;

    public MemoryApiController(AgentMemoryStore memoryStore, MemoryRBACService memoryRBAC) {
        this.memoryStore = memoryStore;
        this.memoryRBAC = memoryRBAC;
    }

    public record MutateMemoryRequest(
        Map<String, Object> state,
        @Nullable Long ttlSeconds,
        @Nullable String runId
    ) {}

    /**
     * Retrieves the latest active memory document for a key.
     */
    @GetMapping("/{key}")
    public ResponseEntity<?> getMemory(
        @PathVariable("key") String key,
        @RequestParam(name = "tenant", required = false, defaultValue = "default-tenant") String tenantId,
        @RequestParam(name = "agent", required = false) @Nullable String agentName,
        @RequestHeader(name = "X-User-Id", required = false, defaultValue = "system") String userId,
        @RequestHeader(name = "X-User-Groups", required = false) @Nullable String userGroupsHeader
    ) {
        String effectiveAgent = (agentName != null && !agentName.isBlank()) ? agentName : "system-agent";
        String physKey = memoryRBAC.resolvePhysicalKey(tenantId, effectiveAgent, key);

        Optional<MemoryRecord> recordOpt = memoryStore.get(tenantId, physKey);
        if (recordOpt.isPresent()) {
            return ResponseEntity.ok(recordOpt.get());
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
            "error", "MEMORY_KEY_NOT_FOUND",
            "key", key,
            "physicalKey", physKey,
            "tenant", tenantId
        ));
    }

    /**
     * Mutates or creates active memory state for a key.
     */
    @PostMapping("/{key}")
    public ResponseEntity<?> setMemory(
        @PathVariable("key") String key,
        @RequestBody MutateMemoryRequest req,
        @RequestParam(name = "tenant", required = false, defaultValue = "default-tenant") String tenantId,
        @RequestParam(name = "agent", required = false) @Nullable String agentName,
        @RequestHeader(name = "X-User-Id", required = false, defaultValue = "system") String userId,
        @RequestHeader(name = "X-User-Groups", required = false) @Nullable String userGroupsHeader
    ) {
        String effectiveAgent = (agentName != null && !agentName.isBlank()) ? agentName : "system-agent";
        String physKey = memoryRBAC.resolvePhysicalKey(tenantId, effectiveAgent, key);

        long ttl = (req.ttlSeconds() != null && req.ttlSeconds() > 0) ? req.ttlSeconds() : 86400L;
        String runId = req.runId() != null ? req.runId() : "manual-api";

        memoryStore.set(tenantId, physKey, req.state() != null ? req.state() : Map.of(), ttl, runId);

        Optional<MemoryRecord> updated = memoryStore.get(tenantId, physKey);
        return ResponseEntity.ok(updated.orElse(new MemoryRecord(
            physKey, tenantId, req.state() != null ? req.state() : Map.of(), null, runId, ttl
        )));
    }

    /**
     * Retrieves the historical snapshot log for a memory key.
     */
    @GetMapping("/{key}/history")
    public ResponseEntity<?> getMemoryHistory(
        @PathVariable("key") String key,
        @RequestParam(name = "tenant", required = false, defaultValue = "default-tenant") String tenantId,
        @RequestParam(name = "agent", required = false) @Nullable String agentName,
        @RequestParam(name = "limit", required = false, defaultValue = "20") int limit
    ) {
        String effectiveAgent = (agentName != null && !agentName.isBlank()) ? agentName : "system-agent";
        String physKey = memoryRBAC.resolvePhysicalKey(tenantId, effectiveAgent, key);

        List<MemorySnapshotRecord> history = memoryStore.getHistory(tenantId, physKey, Math.max(1, Math.min(limit, 100)));
        return ResponseEntity.ok(Map.of(
            "key", key,
            "physicalKey", physKey,
            "tenant", tenantId,
            "count", history.size(),
            "history", history
        ));
    }

    /**
     * Deletes active memory and snapshot history for a key.
     */
    @DeleteMapping("/{key}")
    public ResponseEntity<?> deleteMemory(
        @PathVariable("key") String key,
        @RequestParam(name = "tenant", required = false, defaultValue = "default-tenant") String tenantId,
        @RequestParam(name = "agent", required = false) @Nullable String agentName
    ) {
        String effectiveAgent = (agentName != null && !agentName.isBlank()) ? agentName : "system-agent";
        String physKey = memoryRBAC.resolvePhysicalKey(tenantId, effectiveAgent, key);

        memoryStore.delete(tenantId, physKey);
        return ResponseEntity.ok(Map.of(
            "status", "DELETED",
            "key", key,
            "physicalKey", physKey,
            "tenant", tenantId
        ));
    }

    @ExceptionHandler(MemoryAccessDeniedException.class)
    public ResponseEntity<?> handleAccessDenied(MemoryAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
            "error", "FORBIDDEN",
            "message", ex.getMessage(),
            "key", ex.memoryKey(),
            "action", ex.attemptedAction()
        ));
    }
}

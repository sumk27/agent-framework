package com.agentplatform.gitops;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.gitops.PromotionRequest.PromotionStatus;
import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service orchestrating the Maker-Checker Four-Eyes Promotion Lifecycle.
 * Enforces separation of duties (maker cannot be checker) and verifies that checkers
 * belong to the agent's spec-defined Code Owner group or possess platform-admin privileges.
 */
@Service
public class PromotionApprovalService {

    private static final Logger log = LoggerFactory.getLogger(PromotionApprovalService.class);

    private final @Nullable ClusterConfigStore configStore;
    private final ObjectMapper objectMapper;
    private final Map<String, Map<String, PromotionRequest>> inMemoryStore = new ConcurrentHashMap<>();

    public PromotionApprovalService(@Nullable ClusterConfigStore configStore) {
        this(configStore, defaultMapper());
    }

    public PromotionApprovalService(@Nullable ClusterConfigStore configStore, ObjectMapper objectMapper) {
        this.configStore = configStore;
        this.objectMapper = objectMapper;
    }

    private static ObjectMapper defaultMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        return mapper;
    }

    /**
     * Creates a new promotion request initiated by a Maker.
     */
    public PromotionRequest createRequest(
            String tenantId,
            String agentName,
            String candidateBranch,
            String candidateVersion,
            String makerId,
            List<String> makerGroups,
            @Nullable String specDiff,
            @Nullable Map<String, Object> verificationReport) {

        String id = "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        PromotionRequest request = new PromotionRequest(
                id,
                tenantId,
                agentName,
                candidateBranch,
                candidateVersion,
                "prod",
                makerId,
                makerGroups,
                Instant.now(),
                PromotionRequest.PromotionStatus.PENDING_APPROVAL,
                null,
                null,
                null,
                null,
                specDiff,
                verificationReport);

        saveRequest(request);
        log.info("Created promotion request '{}' for agent '{}/{}' on branch '{}' by maker '{}'",
                id, tenantId, agentName, candidateBranch, makerId);
        return request;
    }

    /**
     * Retrieves a promotion request by tenant, agent, and request ID.
     */
    public Optional<PromotionRequest> getRequest(String tenantId, String agentName, String requestId) {
        if (configStore != null) {
            String key = storageKey(tenantId, agentName, requestId);
            Optional<String> valOpt = configStore.get(key);
            if (valOpt.isPresent()) {
                try {
                    PromotionRequest req = objectMapper.readValue(valOpt.get(), PromotionRequest.class);
                    cacheRequest(req);
                    return Optional.of(req);
                } catch (Exception e) {
                    log.warn("Failed to parse promotion request from ClusterConfigStore at '{}': {}", key, e.getMessage());
                }
            }
        }

        Map<String, PromotionRequest> agentMap = inMemoryStore.get(tenantId + ":" + agentName);
        if (agentMap != null) {
            return Optional.ofNullable(agentMap.get(requestId));
        }
        return Optional.empty();
    }

    /**
     * Lists all promotion requests for an agent, optionally filtered by status.
     */
    public List<PromotionRequest> listRequests(
            String tenantId,
            String agentName,
            @Nullable PromotionStatus statusFilter) {

        Map<String, PromotionRequest> combined = new HashMap<>();

        Map<String, PromotionRequest> local = inMemoryStore.get(tenantId + ":" + agentName);
        if (local != null) {
            combined.putAll(local);
        }

        if (configStore != null) {
            String prefix = "promotion_req:" + tenantId + ":" + agentName + ":";
            Map<String, String> stored = configStore.getPrefix(prefix);
            for (String json : stored.values()) {
                try {
                    PromotionRequest req = objectMapper.readValue(json, PromotionRequest.class);
                    combined.put(req.id(), req);
                } catch (Exception e) {
                    log.warn("Failed to parse promotion request json from config store: {}", e.getMessage());
                }
            }
        }

        List<PromotionRequest> result = new ArrayList<>(combined.values());
        if (statusFilter != null) {
            result = new ArrayList<>(result.stream().filter(r -> r.status() == statusFilter).toList());
        }

        result.sort(Comparator.comparing(PromotionRequest::requestedAt).reversed());
        return result;
    }

    /**
     * Approves a promotion request, enforcing the Four-Eyes principle (Maker != Checker)
     * and Code Owner / Platform Admin verification.
     */
    public PromotionRequest approve(
            String tenantId,
            String agentName,
            String requestId,
            String checkerId,
            List<String> checkerGroups,
            @Nullable String comment,
            AgentSpec candidateSpec) {

        PromotionRequest existing = getRequest(tenantId, agentName, requestId)
                .orElseThrow(() -> new IllegalArgumentException("Promotion request not found: " + requestId));

        if (existing.status() != PromotionRequest.PromotionStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Promotion request '" + requestId + "' is not pending approval (current status: " + existing.status() + ")");
        }

        // 1. Enforce Separation of Duties (Four-Eyes Principle)
        if (checkerId.equalsIgnoreCase(existing.makerId())) {
            throw new SecurityException("Separation of duties violation: Maker '" + checkerId +
                    "' cannot approve their own promotion request. A different Code Owner or Platform Admin must sign off.");
        }

        // 2. Enforce Authority: Code Owner or Platform Admin
        boolean isAdmin = checkerGroups.contains("platform-admin") || checkerGroups.contains("admins");
        String ownerGroup = candidateSpec.rbac() != null ? candidateSpec.rbac().ownerGroup() : null;
        boolean isCodeOwner = (ownerGroup == null || ownerGroup.isBlank()) || checkerGroups.contains(ownerGroup);

        if (!isAdmin && !isCodeOwner) {
            throw new SecurityException("Checker '" + checkerId + "' with groups " + checkerGroups +
                    " is not authorized to approve. Must belong to Code Owner group '" + ownerGroup + "' or 'platform-admin'.");
        }

        String checkerRole = isAdmin ? "platform-admin" : "code-owner";

        PromotionRequest approved = new PromotionRequest(
                existing.id(),
                existing.tenantId(),
                existing.agentName(),
                existing.candidateBranch(),
                existing.candidateVersion(),
                existing.targetEnvironment(),
                existing.makerId(),
                existing.makerGroups(),
                existing.requestedAt(),
                PromotionRequest.PromotionStatus.APPROVED,
                checkerId,
                checkerRole,
                comment,
                Instant.now(),
                existing.specDiff(),
                existing.verificationReport());

        saveRequest(approved);
        log.info("Promotion request '{}' approved by checker '{}' (role: '{}')", requestId, checkerId, checkerRole);
        return approved;
    }

    /**
     * Rejects a promotion request with a reviewer reason.
     */
    public PromotionRequest reject(
            String tenantId,
            String agentName,
            String requestId,
            String checkerId,
            List<String> checkerGroups,
            String reason,
            AgentSpec candidateSpec) {

        PromotionRequest existing = getRequest(tenantId, agentName, requestId)
                .orElseThrow(() -> new IllegalArgumentException("Promotion request not found: " + requestId));

        if (existing.status() != PromotionRequest.PromotionStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Promotion request '" + requestId + "' is not pending approval (current status: " + existing.status() + ")");
        }

        // Enforce Authority: Code Owner or Platform Admin
        boolean isAdmin = checkerGroups.contains("platform-admin") || checkerGroups.contains("admins");
        String ownerGroup = candidateSpec.rbac() != null ? candidateSpec.rbac().ownerGroup() : null;
        boolean isCodeOwner = (ownerGroup == null || ownerGroup.isBlank()) || checkerGroups.contains(ownerGroup);

        if (!isAdmin && !isCodeOwner) {
            throw new SecurityException("Checker '" + checkerId + "' with groups " + checkerGroups +
                    " is not authorized to reject. Must belong to Code Owner group '" + ownerGroup + "' or 'platform-admin'.");
        }

        String checkerRole = isAdmin ? "platform-admin" : "code-owner";

        PromotionRequest rejected = new PromotionRequest(
                existing.id(),
                existing.tenantId(),
                existing.agentName(),
                existing.candidateBranch(),
                existing.candidateVersion(),
                existing.targetEnvironment(),
                existing.makerId(),
                existing.makerGroups(),
                existing.requestedAt(),
                PromotionRequest.PromotionStatus.REJECTED,
                checkerId,
                checkerRole,
                reason,
                Instant.now(),
                existing.specDiff(),
                existing.verificationReport());

        saveRequest(rejected);
        log.info("Promotion request '{}' rejected by checker '{}' (role: '{}', reason: '{}')",
                requestId, checkerId, checkerRole, reason);
        return rejected;
    }

    private void saveRequest(PromotionRequest req) {
        cacheRequest(req);
        if (configStore != null) {
            String key = storageKey(req.tenantId(), req.agentName(), req.id());
            try {
                String json = objectMapper.writeValueAsString(req);
                configStore.set(key, json);
            } catch (Exception e) {
                log.warn("Failed to write promotion request to ClusterConfigStore at '{}': {}", key, e.getMessage());
            }
        }
    }

    private void cacheRequest(PromotionRequest req) {
        inMemoryStore.computeIfAbsent(req.tenantId() + ":" + req.agentName(), k -> new ConcurrentHashMap<>())
                .put(req.id(), req);
    }

    private String storageKey(String tenantId, String agentName, String requestId) {
        return "promotion_req:" + tenantId + ":" + agentName + ":" + requestId;
    }
}

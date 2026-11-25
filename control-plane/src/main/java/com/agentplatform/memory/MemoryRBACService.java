package com.agentplatform.memory;

import com.agentplatform.security.rbac.RBACManager;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MemoryClaimDef;
import com.agentplatform.spec.model.MemoryConfig;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Enterprise Hard-Gate RBAC and Field-Masking Enforcement Service for Agent Memory.
 * Enforces zero-trust isolation:
 * 1. Private agent memory is accessible only to the agent and its ownerGroup.
 * 2. Shared memory is accessible only to whitelisted allowedGroups.
 * 3. Write access is restricted to ownerGroup unless explicitly configured.
 * 4. Automatic field-level stripping for reader agents (publicFields filtering).
 */
public class MemoryRBACService {

    public enum MemoryAction {
        READ,
        WRITE,
        DELETE
    }

    /**
     * Resolves the canonical physical storage key for an agent's memory operation.
     * Supports group-scoped path syntax: "group/topic" -> "group:tenant:group:memory:topic".
     */
    public String resolvePhysicalKey(String tenantId, String agentName, @Nullable String requestedKey) {
        String cleanTenant = (tenantId == null || tenantId.isBlank()) ? "default-tenant" : tenantId.trim();
        if (requestedKey == null || requestedKey.isBlank() || requestedKey.equalsIgnoreCase("private")) {
            return "agent:" + cleanTenant + ":" + agentName + ":private";
        }
        String cleanKey = requestedKey.trim();
        if (cleanKey.contains("/")) {
            String[] parts = cleanKey.split("/", 2);
            return "group:" + cleanTenant + ":" + parts[0] + ":memory:" + parts[1];
        }
        return "shared:" + cleanTenant + ":" + cleanKey;
    }

    /**
     * Validates whether an agent execution has authorization to perform an action on a memory key.
     * Throws MemoryAccessDeniedException if unauthorized.
     */
    public void validateAgentAccess(
        AgentSpec agentSpec,
        String requestedKey,
        MemoryAction action,
        @Nullable MemoryConfig targetMemoryConfig
    ) {
        String agentName = agentSpec.metadata().name();
        String ownerGroup = agentSpec.rbac().ownerGroup();
        List<String> callerGroups = agentSpec.rbac().allowedGroups();

        // 1. Private Agent Memory: Always authorized for the agent itself
        if (requestedKey == null || requestedKey.isBlank() || requestedKey.equalsIgnoreCase("private")
            || requestedKey.equalsIgnoreCase(agentName)) {
            return;
        }

        // 2. Shared Memory Validation
        if (targetMemoryConfig == null) {
            // Check if key is group-scoped: group/topic
            if (requestedKey.contains("/")) {
                String targetGroup = requestedKey.split("/", 2)[0];
                boolean isGroupMember = targetGroup.equals(ownerGroup) || callerGroups.contains(targetGroup);
                if (isGroupMember) {
                    return; // Same-group members have direct access to their team blackboards
                }
            }

            // Check if agent explicitly claimed this shared memory key
            Optional<MemoryClaimDef> claimOpt = agentSpec.memory().claims().stream()
                .filter(c -> c.key().equalsIgnoreCase(requestedKey))
                .findFirst();

            if (claimOpt.isEmpty() && !requestedKey.equalsIgnoreCase(agentSpec.memory().sharedKey())) {
                throw new MemoryAccessDeniedException(
                    requestedKey,
                    action.name(),
                    String.format("Agent '%s' did not declare or claim shared memory key '%s'.", agentName, requestedKey)
                );
            }

            if (claimOpt.isPresent() && action == MemoryAction.WRITE && claimOpt.get().isReadOnly()) {
                throw new MemoryAccessDeniedException(
                    requestedKey,
                    action.name(),
                    String.format("Agent '%s' holds a READ_ONLY claim on shared memory '%s'. Write mutations prohibited.",
                        agentName, requestedKey)
                );
            }
            return;
        }

        // Target memory config has explicit security rules
        String effectiveTargetGroup = targetMemoryConfig.ownerGroup();
        if (effectiveTargetGroup == null && requestedKey.contains("/")) {
            effectiveTargetGroup = requestedKey.split("/", 2)[0];
        }

        boolean isOwner = effectiveTargetGroup != null
            && (effectiveTargetGroup.equals(ownerGroup) || callerGroups.contains(effectiveTargetGroup));
        boolean isAllowed = targetMemoryConfig.allowedGroups().stream().anyMatch(callerGroups::contains)
            || (effectiveTargetGroup != null && effectiveTargetGroup.equals(ownerGroup));

        if (!isOwner && !isAllowed) {
            throw new MemoryAccessDeniedException(
                requestedKey,
                action.name(),
                String.format("Agent '%s' (groups: %s) is not in target memory's ownerGroup (%s) or allowedGroups (%s).",
                    agentName, callerGroups, targetMemoryConfig.ownerGroup(), targetMemoryConfig.allowedGroups())
            );
        }

        // Check write permissions
        if (action == MemoryAction.WRITE || action == MemoryAction.DELETE) {
            boolean canWrite = isOwner || "allowed_groups".equalsIgnoreCase(targetMemoryConfig.writeAccess());
            if (!canWrite) {
                throw new MemoryAccessDeniedException(
                    requestedKey,
                    action.name(),
                    String.format("Memory '%s' is configured for writeAccess='owner_only'. Agent '%s' is not in ownerGroup '%s'.",
                        requestedKey, agentName, targetMemoryConfig.ownerGroup())
                );
            }
        }
    }

    /**
     * Validates whether a human/external user principal has authorization to access memory via REST API.
     */
    public void validateUserPrincipalAccess(
        RBACManager.UserPrincipal principal,
        String memoryKey,
        MemoryConfig memoryConfig,
        MemoryAction action
    ) {
        if (principal.isSystemAdmin()) {
            return; // Platform admin bypass
        }

        List<String> userGroups = principal.groups() != null ? principal.groups() : List.of();
        boolean isOwner = memoryConfig.ownerGroup() != null && userGroups.contains(memoryConfig.ownerGroup());
        boolean isAllowed = memoryConfig.allowedGroups().stream().anyMatch(userGroups::contains);

        if (!isOwner && !isAllowed) {
            throw new MemoryAccessDeniedException(
                memoryKey,
                action.name(),
                String.format("User '%s' (groups: %s) lacks required permission on memory '%s'.",
                    principal.userId(), userGroups, memoryKey)
            );
        }

        if (action == MemoryAction.WRITE || action == MemoryAction.DELETE) {
            boolean canWrite = isOwner || "allowed_groups".equalsIgnoreCase(memoryConfig.writeAccess());
            if (!canWrite) {
                throw new MemoryAccessDeniedException(
                    memoryKey,
                    action.name(),
                    String.format("User '%s' lacks write permission on owner_only memory '%s'.",
                        principal.userId(), memoryKey)
                );
            }
        }
    }

    /**
     * Field-level data masking: strips sensitive internal fields if caller is a reader (not in ownerGroup).
     */
    public Map<String, Object> maskSensitiveFields(
        Map<String, Object> rawState,
        MemoryConfig memoryConfig,
        boolean isOwner
    ) {
        if (isOwner || memoryConfig.publicFields().isEmpty()) {
            return Map.copyOf(rawState);
        }

        Map<String, Object> sanitized = new HashMap<>();
        for (String field : memoryConfig.publicFields()) {
            if (rawState.containsKey(field)) {
                sanitized.put(field, rawState.get(field));
            }
        }
        return Collections.unmodifiableMap(sanitized);
    }
}

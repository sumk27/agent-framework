package com.agentplatform.security.rbac;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.RBACConfig;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages 4-Tier Scoped RBAC (Global -> Org -> Group -> User)
 * and hierarchical credential resolution.
 */
public class RBACManager {

    private final Map<String, String> globalSecrets = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> orgSecrets = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> groupSecrets = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> userSecrets = new ConcurrentHashMap<>();

    public record UserPrincipal(
        String userId,
        String orgId,
        List<String> groups,
        boolean isSystemAdmin
    ) {}

    public enum AgentAction {
        VIEW_DEV,
        EXECUTE_DEV,
        PROMOTE_PROD,
        EXECUTE_PROD
    }

    /**
     * Checks if a user is authorized to perform an action on an agent.
     */
    public boolean isAuthorized(UserPrincipal user, AgentSpec spec, AgentAction action) {
        if (user.isSystemAdmin()) {
            return true;
        }

        RBACConfig rbac = spec.rbac();
        boolean isOwnerGroup = rbac.ownerGroup() != null && user.groups().contains(rbac.ownerGroup());
        boolean isAllowedGroup = rbac.allowedGroups().stream().anyMatch(user.groups()::contains);
        boolean isExplicitUser = rbac.allowedUsers().contains(user.userId());

        boolean hasMemberAccess = isOwnerGroup || isAllowedGroup || isExplicitUser;

        return switch (action) {
            case VIEW_DEV, EXECUTE_DEV -> hasMemberAccess;
            case PROMOTE_PROD -> {
                // Team Leads / Owner Group or explicit approval rights required
                if (rbac.requireApprovalToDeploy()) {
                    yield isOwnerGroup;
                }
                yield hasMemberAccess;
            }
            case EXECUTE_PROD -> {
                // In production, allowed groups and users can execute
                yield rbac.allowedGroups().isEmpty() && rbac.allowedUsers().isEmpty() || hasMemberAccess;
            }
        };
    }

    /**
     * Resolves a secret reference by searching the 4-tier hierarchy:
     * User -> Group -> Org -> Global.
     */
    public Optional<String> resolveSecret(UserPrincipal user, String secretName) {
        // 1. User tier
        Map<String, String> uMap = userSecrets.get(user.userId());
        if (uMap != null && uMap.containsKey(secretName)) {
            return Optional.of(uMap.get(secretName));
        }

        // 2. Group tier (first matching user group)
        for (String group : user.groups()) {
            Map<String, String> gMap = groupSecrets.get(group);
            if (gMap != null && gMap.containsKey(secretName)) {
                return Optional.of(gMap.get(secretName));
            }
        }

        // 3. Org tier
        if (user.orgId() != null) {
            Map<String, String> oMap = orgSecrets.get(user.orgId());
            if (oMap != null && oMap.containsKey(secretName)) {
                return Optional.of(oMap.get(secretName));
            }
        }

        // 4. Global tier
        return Optional.ofNullable(globalSecrets.get(secretName));
    }

    public void setGlobalSecret(String key, String value) { globalSecrets.put(key, value); }
    public void setOrgSecret(String orgId, String key, String value) { orgSecrets.computeIfAbsent(orgId, k -> new ConcurrentHashMap<>()).put(key, value); }
    public void setGroupSecret(String group, String key, String value) { groupSecrets.computeIfAbsent(group, k -> new ConcurrentHashMap<>()).put(key, value); }
    public void setUserSecret(String userId, String key, String value) { userSecrets.computeIfAbsent(userId, k -> new ConcurrentHashMap<>()).put(key, value); }
}

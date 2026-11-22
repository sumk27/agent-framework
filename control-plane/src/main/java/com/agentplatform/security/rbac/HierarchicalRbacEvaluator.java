package com.agentplatform.security.rbac;

import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

/**
 * Enterprise Hierarchical Policy Decision Point (PDP).
 * Evaluates authorization decisions across the universal resource hierarchy with:
 * <ul>
 *   <li>Sub-group expansion and wildcard matching (e.g. engineering/fintech/billing -&gt; engineering)</li>
 *   <li>Parent-to-child lineage inheritance</li>
 *   <li>Delegated permission intersection (Agent Scope &#8745; Caller Scope) to prevent Confused Deputy</li>
 *   <li>AWS IAM-style explicit DENY priority (explicit DENY always trumps ALLOW)</li>
 * </ul>
 */
public class HierarchicalRbacEvaluator {

    public record UserPrincipal(
        String userId,
        String tenantId,
        List<String> groups,
        boolean isSystemAdmin
    ) {
        public UserPrincipal {
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            groups = groups != null ? List.copyOf(groups) : List.of();
        }

        public static UserPrincipal systemAdmin(String tenantId) {
            return new UserPrincipal("admin", tenantId, List.of("admins"), true);
        }
    }

    public record AgentPrincipal(
        ResourceArn agentArn,
        Set<String> allowedActionPatterns,
        Set<String> allowedResourcePatterns,
        List<String> groups
    ) {
        public AgentPrincipal {
            Objects.requireNonNull(agentArn, "agentArn must not be null");
            allowedActionPatterns = allowedActionPatterns != null ? Set.copyOf(allowedActionPatterns) : Set.of();
            allowedResourcePatterns = allowedResourcePatterns != null ? Set.copyOf(allowedResourcePatterns) : Set.of();
            groups = groups != null ? List.copyOf(groups) : List.of();
        }
    }

    public record EvaluationResult(
        boolean allowed,
        String reason,
        @Nullable String matchedRule
    ) {
        public static EvaluationResult allow(String reason, @Nullable String matchedRule) {
            return new EvaluationResult(true, reason, matchedRule);
        }

        public static EvaluationResult deny(String reason) {
            return new EvaluationResult(false, reason, null);
        }
    }

    /**
     * Evaluates access for a caller, optionally intersecting with an agent principal if delegated.
     */
    public EvaluationResult evaluate(
        UserPrincipal caller,
        @Nullable AgentPrincipal agent,
        String action,
        ResourceObject resource,
        Function<ResourceArn, Optional<ResourceObject>> lineageResolver
    ) {
        // Step 1: Collect full resource lineage (target -> parent -> root)
        List<ResourceObject> lineage = buildLineage(resource, lineageResolver);

        // Step 2: Check for ANY explicit DENY in the lineage for this action
        for (ResourceObject node : lineage) {
            for (String denyPattern : node.acl().explicitDenyActions()) {
                if (matchesAction(denyPattern, action)) {
                    return EvaluationResult.deny("Explicit DENY matched at resource [" + node.arn() + "] rule [" + denyPattern + "]");
                }
            }
        }

        // Step 3: Evaluate Caller Permissions
        EvaluationResult callerResult = evaluateCaller(caller, action, lineage);
        if (!callerResult.allowed()) {
            return callerResult;
        }

        // Step 4: If this is delegated execution via an Agent, enforce intersection (Agent Scope ∩ Caller Scope)
        if (agent != null) {
            EvaluationResult agentResult = evaluateAgent(agent, action, resource);
            if (!agentResult.allowed()) {
                return EvaluationResult.deny("Confused Deputy Prevention: Agent [" + agent.agentArn()
                    + "] lacks permission for action [" + action + "] on [" + resource.arn() + "]");
            }
        }

        return callerResult;
    }

    private EvaluationResult evaluateCaller(UserPrincipal caller, String action, List<ResourceObject> lineage) {
        if (caller.isSystemAdmin()) {
            return EvaluationResult.allow("System Admin bypass on tenant: " + caller.tenantId(), "SYSTEM_ADMIN");
        }

        Set<String> expandedUserGroups = expandGroups(caller.groups());

        // Check lineage starting from child up to root
        for (int i = 0; i < lineage.size(); i++) {
            ResourceObject node = lineage.get(i);
            ResourceAcl acl = node.acl();

            // A. Primary owner check
            if (caller.userId().equals(acl.primaryOwner())) {
                return EvaluationResult.allow("Primary owner access granted at " + node.arn(), "PRIMARY_OWNER");
            }

            // B. Owner group check
            if (acl.ownerGroup() != null && expandedUserGroups.contains(acl.ownerGroup())) {
                return EvaluationResult.allow("Owner group [" + acl.ownerGroup() + "] access granted at " + node.arn(), "OWNER_GROUP");
            }

            // C. Explicit user rules
            for (ResourceAcl.UserAccessRule userRule : acl.userRules()) {
                if (userRule.userId().equals(caller.userId())) {
                    for (String allowedAction : userRule.allowedActions()) {
                        if (matchesAction(allowedAction, action)) {
                            return EvaluationResult.allow("User rule matched at " + node.arn(), "USER_RULE:" + allowedAction);
                        }
                    }
                }
            }

            // D. Hierarchical group rules
            for (ResourceAcl.GroupAccessRule groupRule : acl.groupRules()) {
                if (matchesGroupRule(groupRule.groupPath(), caller.groups(), expandedUserGroups)) {
                    for (String allowedAction : groupRule.allowedActions()) {
                        if (matchesAction(allowedAction, action)) {
                            return EvaluationResult.allow("Group rule [" + groupRule.groupPath() + "] matched at " + node.arn(), "GROUP_RULE:" + allowedAction);
                        }
                    }
                }
            }

            // If inheritance is stopped at this node, don't check higher ancestors
            if (!acl.inheritParentAcl()) {
                break;
            }
        }

        return EvaluationResult.deny("Default DENY: No matching allow rule for user [" + caller.userId()
            + "] on action [" + action + "]");
    }

    private EvaluationResult evaluateAgent(AgentPrincipal agent, String action, ResourceObject resource) {
        String arnStr = resource.arn().toArnString();

        // 1. Check if resource is within agent's allowed resource boundaries
        boolean resourceAllowed = agent.allowedResourcePatterns().isEmpty() ||
            agent.allowedResourcePatterns().stream().anyMatch(pattern -> resource.arn().matches(pattern));

        if (!resourceAllowed) {
            return EvaluationResult.deny("Agent boundary excludes target resource: " + arnStr);
        }

        // 2. Check if action is within agent's allowed actions
        boolean actionAllowed = agent.allowedActionPatterns().isEmpty() ||
            agent.allowedActionPatterns().stream().anyMatch(pattern -> matchesAction(pattern, action));

        if (!actionAllowed) {
            return EvaluationResult.deny("Agent boundary excludes action: " + action);
        }

        return EvaluationResult.allow("Agent authorized within boundary", "AGENT_BOUNDARY");
    }

    private List<ResourceObject> buildLineage(
        ResourceObject target,
        Function<ResourceArn, Optional<ResourceObject>> resolver
    ) {
        List<ResourceObject> lineage = new ArrayList<>();
        lineage.add(target);

        ResourceObject current = target;
        Set<String> visited = new HashSet<>();
        visited.add(target.arn().toArnString());

        while (current.acl().inheritParentAcl()) {
            ResourceArn parentArn = current.parentArn();
            if (parentArn == null) {
                // Try deriving parentArn from ResourceArn structure if not explicitly set
                parentArn = current.arn().parentArn();
            }
            if (parentArn == null || visited.contains(parentArn.toArnString())) {
                break;
            }
            Optional<ResourceObject> parentOpt = resolver.apply(parentArn);
            if (parentOpt.isEmpty()) {
                break;
            }
            current = parentOpt.get();
            visited.add(current.arn().toArnString());
            lineage.add(current);
        }

        return lineage;
    }

    /**
     * Expands sub-group paths to include all ancestor groups.
     * Example: "engineering/fintech/billing" -> {"engineering/fintech/billing", "engineering/fintech", "engineering"}
     */
    public Set<String> expandGroups(List<String> groups) {
        Set<String> expanded = new HashSet<>(groups);
        for (String g : groups) {
            String[] segments = g.split("/");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segments.length - 1; i++) {
                if (i > 0) sb.append("/");
                sb.append(segments[i]);
                expanded.add(sb.toString());
            }
        }
        return expanded;
    }

    /**
     * Checks if a group rule pattern matches any of the caller's groups or their expanded ancestors.
     */
    public boolean matchesGroupRule(String rulePattern, List<String> rawGroups, Set<String> expandedGroups) {
        if (rulePattern.equals("*")) {
            return true;
        }

        // Direct match against expanded group ancestry
        if (expandedGroups.contains(rulePattern)) {
            return true;
        }

        // Wildcard match (e.g. engineering/fintech/* or engineering/**)
        for (String rawGroup : rawGroups) {
            if (matchesWildcard(rulePattern, rawGroup)) {
                return true;
            }
        }

        return false;
    }

    private boolean matchesWildcard(String pattern, String value) {
        if (pattern.equals("**") || pattern.equals("*")) {
            return true;
        }
        if (pattern.endsWith("/**")) {
            String prefix = pattern.substring(0, pattern.length() - 3);
            return value.equals(prefix) || value.startsWith(prefix + "/");
        }
        if (pattern.endsWith("/*")) {
            String prefix = pattern.substring(0, pattern.length() - 2);
            if (value.startsWith(prefix + "/")) {
                String remainder = value.substring(prefix.length() + 1);
                return !remainder.contains("/");
            }
            return false;
        }
        return pattern.equals(value);
    }

    /**
     * Checks if an action pattern (e.g. "tool:*" or "tool:execute" or "*") matches requested action.
     */
    public boolean matchesAction(String pattern, String action) {
        if (pattern.equals("*") || pattern.equals(action)) {
            return true;
        }
        if (pattern.endsWith(":*")) {
            String prefix = pattern.substring(0, pattern.length() - 2);
            int colonIdx = action.indexOf(':');
            if (colonIdx > 0) {
                return action.substring(0, colonIdx).equals(prefix);
            }
        }
        return false;
    }
}

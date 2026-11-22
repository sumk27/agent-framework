package com.agentplatform.security.resource;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Universal Access Control List (ACL) attached to every {@link ResourceObject}.
 * Supports primary ownership, hierarchical sub-group rules, user-specific rules,
 * parent ACL inheritance, and explicit denial gates.
 */
public record ResourceAcl(
    String primaryOwner,
    @Nullable String ownerGroup,
    List<GroupAccessRule> groupRules,
    List<UserAccessRule> userRules,
    boolean inheritParentAcl,
    Set<String> explicitDenyActions
) {
    public ResourceAcl {
        Objects.requireNonNull(primaryOwner, "primaryOwner must not be null");
        groupRules = groupRules != null ? List.copyOf(groupRules) : List.of();
        userRules = userRules != null ? List.copyOf(userRules) : List.of();
        explicitDenyActions = explicitDenyActions != null ? Set.copyOf(explicitDenyActions) : Set.of();
    }

    public static ResourceAcl defaultAcl(String primaryOwner, @Nullable String ownerGroup) {
        return new ResourceAcl(
            primaryOwner,
            ownerGroup,
            List.of(),
            List.of(),
            true,
            Set.of()
        );
    }

    public record GroupAccessRule(
        String groupPath,
        Set<String> allowedActions,
        String role
    ) {
        public GroupAccessRule {
            Objects.requireNonNull(groupPath, "groupPath must not be null");
            allowedActions = Set.copyOf(allowedActions);
            Objects.requireNonNull(role, "role must not be null");
        }
    }

    public record UserAccessRule(
        String userId,
        Set<String> allowedActions,
        String role
    ) {
        public UserAccessRule {
            Objects.requireNonNull(userId, "userId must not be null");
            allowedActions = Set.copyOf(allowedActions);
            Objects.requireNonNull(role, "role must not be null");
        }
    }
}

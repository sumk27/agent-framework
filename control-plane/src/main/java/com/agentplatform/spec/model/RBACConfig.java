package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Role-Based Access Control configuration for Agent ownership and deployment rights.
 */
public record RBACConfig(
    @JsonProperty("ownerGroup")
    String ownerGroup,
    
    @JsonProperty("allowedGroups")
    List<String> allowedGroups,
    
    @JsonProperty("allowedUsers")
    List<String> allowedUsers,
    
    @JsonProperty("requireApprovalToDeploy")
    boolean requireApprovalToDeploy
) {
    public RBACConfig {
        allowedGroups = allowedGroups == null ? List.of() : List.copyOf(allowedGroups);
        allowedUsers = allowedUsers == null ? List.of() : List.copyOf(allowedUsers);
    }

    public static RBACConfig defaultOpen() {
        return new RBACConfig(null, List.of(), List.of(), false);
    }
}

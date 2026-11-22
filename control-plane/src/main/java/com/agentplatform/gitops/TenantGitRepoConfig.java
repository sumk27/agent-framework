package com.agentplatform.gitops;

import java.util.List;
import java.util.Map;

/**
 * Configuration contract for a tenant-specific Git repository.
 * Enables isolated multi-tenant, multi-repository GitOps workflows.
 * Supports distinct, configurable branches for Dev and Prod environments.
 */
public record TenantGitRepoConfig(
    String tenantId,
    String repoId,
    String gitUrl,
    String defaultBranch,
    String targetEnvironment,
    String webhookSecret,
    String targetNamespace,
    boolean autoPromoteOnMerge,
    List<String> specPaths,
    Map<String, String> metadata,
    String devBranch,
    String prodBranch
) {
    public TenantGitRepoConfig(
        String tenantId,
        String repoId,
        String gitUrl,
        String defaultBranch,
        String targetEnvironment,
        String webhookSecret,
        String targetNamespace,
        boolean autoPromoteOnMerge,
        List<String> specPaths,
        Map<String, String> metadata
    ) {
        this(tenantId, repoId, gitUrl, defaultBranch, targetEnvironment, webhookSecret, targetNamespace, autoPromoteOnMerge, specPaths, metadata, "dev", "main");
    }

    public TenantGitRepoConfig {
        specPaths = specPaths == null ? List.of("agents/**.yaml") : List.copyOf(specPaths);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        targetEnvironment = targetEnvironment == null || targetEnvironment.isBlank() ? "dev" : targetEnvironment;
        targetNamespace = targetNamespace == null || targetNamespace.isBlank() ? "default" : targetNamespace;
        devBranch = devBranch == null || devBranch.isBlank() ? "dev" : devBranch;
        prodBranch = prodBranch == null || prodBranch.isBlank() ? "main" : prodBranch;
    }
}

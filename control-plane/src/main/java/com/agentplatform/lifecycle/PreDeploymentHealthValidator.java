package com.agentplatform.lifecycle;

import com.agentplatform.catalog.ToolCatalogService;
import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.SecurityCredentialStore;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.MCPDef;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Pre-Deployment Health & Connectivity Validator for Internal Tools and MCP Servers.
 * Validates that all declared MCP servers and local tools expose a functioning Health API
 * (with authentication if required, or without authentication if unauthenticated),
 * verifying connectivity and readiness before an agent can be deployed or promoted to production.
 */
public class PreDeploymentHealthValidator {

    private static final Logger log = LoggerFactory.getLogger(PreDeploymentHealthValidator.class);

    public record ToolHealthCheckResult(
        String name,
        String type, // "MCP" or "LOCAL_TOOL"
        boolean healthy,
        int statusCode,
        @Nullable String details,
        @Nullable String error
    ) {}

    public record HealthValidationReport(
        boolean allHealthy,
        int totalProbed,
        int healthyCount,
        List<ToolHealthCheckResult> results
    ) {}

    @FunctionalInterface
    public interface MCPProbe {
        ToolHealthCheckResult probe(MCPDef mcp, @Nullable String token);
    }

    @FunctionalInterface
    public interface LocalToolProbe {
        ToolHealthCheckResult probe(LocalToolDef tool);
    }

    private final @Nullable SecurityCredentialStore securityStore;
    private final MCPProbe mcpProbe;
    private final LocalToolProbe localToolProbe;
    private final @Nullable ToolCatalogService catalogService;

    public PreDeploymentHealthValidator(
        @Nullable SecurityCredentialStore securityStore,
        MCPProbe mcpProbe,
        LocalToolProbe localToolProbe
    ) {
        this(securityStore, mcpProbe, localToolProbe, null);
    }

    public PreDeploymentHealthValidator(
        @Nullable SecurityCredentialStore securityStore,
        MCPProbe mcpProbe,
        LocalToolProbe localToolProbe,
        @Nullable ToolCatalogService catalogService
    ) {
        this.securityStore = securityStore;
        this.mcpProbe = mcpProbe;
        this.localToolProbe = localToolProbe;
        this.catalogService = catalogService;
    }

    /**
     * Probes all declared MCP servers and local tools in the candidate specification.
     *
     * @param spec The candidate AgentSpec to validate.
     * @param tenantId The deployment tenant ID used to resolve scoped credentials.
     * @return HealthValidationReport summarizing the health of every tool.
     */
    public HealthValidationReport validateAll(AgentSpec spec, String tenantId) {
        List<ToolHealthCheckResult> results = new ArrayList<>();

        // 1. Probe MCP servers
        for (MCPDef mcp : spec.tools().mcp()) {
            String token = null;
            if (mcp.requireAuthForHealth()) {
                if (securityStore != null) {
                    Optional<CredentialRecord> cred = securityStore.getCredential(
                        tenantId, mcp.scope().toUpperCase(), "system", mcp.name()
                    );
                    if (cred.isEmpty() && spec.rbac() != null && spec.rbac().ownerGroup() != null) {
                        cred = securityStore.getCredential(
                            tenantId, mcp.scope().toUpperCase(), spec.rbac().ownerGroup(), mcp.name()
                        );
                    }
                    if (cred.isEmpty()) {
                        cred = securityStore.getCredential(tenantId, "GLOBAL", "global", mcp.name());
                    }
                    if (cred.isPresent()) {
                        token = cred.get().secretValue();
                    }
                }
                if (token == null) {
                    log.warn("Health probe failed for MCP '{}': Authentication required but no credential found in store", mcp.name());
                    results.add(new ToolHealthCheckResult(
                        mcp.name(), "MCP", false, 401, null, "Authentication required for health probe but no credential found"
                    ));
                    continue;
                }
            }

            try {
                ToolHealthCheckResult res = mcpProbe.probe(mcp, token);
                results.add(res);
                if (!res.healthy()) {
                    log.warn("MCP '{}' health probe failed: status={}, error={}", mcp.name(), res.statusCode(), res.error());
                }
            } catch (Exception e) {
                log.warn("MCP '{}' health probe threw exception: {}", mcp.name(), e.getMessage(), e);
                results.add(new ToolHealthCheckResult(mcp.name(), "MCP", false, 500, null, e.getMessage()));
            }
        }

        // 2. Probe Local Tools with health check entrypoints
        for (LocalToolDef tool : spec.tools().local()) {
            if (tool.healthCheckEntrypoint() != null && !tool.healthCheckEntrypoint().isBlank()) {
                try {
                    ToolHealthCheckResult res = localToolProbe.probe(tool);
                    results.add(res);
                    if (!res.healthy()) {
                        log.warn("Local tool '{}' health check failed: {}", tool.name(), res.error());
                    }
                } catch (Exception e) {
                    log.warn("Local tool '{}' health probe threw exception: {}", tool.name(), e.getMessage(), e);
                    results.add(new ToolHealthCheckResult(tool.name(), "LOCAL_TOOL", false, 500, null, e.getMessage()));
                }
            }
        }

        // 3. Probe Tools referenced from the Central Catalog
        if (catalogService != null && !spec.tools().catalog().isEmpty()) {
            for (String ref : spec.tools().catalog()) {
                Optional<LocalToolDef> resolvedLocal = catalogService.resolveLocalTool(tenantId, ref);
                if (resolvedLocal.isPresent()) {
                    LocalToolDef tool = resolvedLocal.get();
                    if (tool.healthCheckEntrypoint() != null && !tool.healthCheckEntrypoint().isBlank()) {
                        try {
                            ToolHealthCheckResult res = localToolProbe.probe(tool);
                            results.add(res);
                        } catch (Exception e) {
                            results.add(new ToolHealthCheckResult(tool.name(), "CATALOG_TOOL", false, 500, null, e.getMessage()));
                        }
                    }
                }
            }
        }

        boolean allHealthy = results.stream().allMatch(ToolHealthCheckResult::healthy);
        long healthyCount = results.stream().filter(ToolHealthCheckResult::healthy).count();

        return new HealthValidationReport(allHealthy, results.size(), (int) healthyCount, List.copyOf(results));
    }
}

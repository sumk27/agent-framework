package com.agentplatform.mcp.registry;

import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.AgentPrincipal;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import com.agentplatform.security.resource.ResourceRegistry;
import com.agentplatform.security.resource.ResourceType;
import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.SecurityCredentialStore;
import com.agentplatform.security.tokenbroker.TokenBroker;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Dedicated MCP Registry Service.
 * Separates MCP Definitions (Blueprints) from MCP Instances (concrete team deployments),
 * registers child tools as first-class governed objects, resolves team-scoped credentials,
 * and authorizes tool invocations via {@link HierarchicalRbacEvaluator}.
 */
public class MCPRegistryService {

    private final ResourceRegistry resourceRegistry;
    private final HierarchicalRbacEvaluator rbacEvaluator;
    private final SecurityCredentialStore credentialStore;
    private final @Nullable TokenBroker tokenBroker;

    public MCPRegistryService(
        ResourceRegistry resourceRegistry,
        HierarchicalRbacEvaluator rbacEvaluator,
        SecurityCredentialStore credentialStore
    ) {
        this(resourceRegistry, rbacEvaluator, credentialStore, null);
    }

    public MCPRegistryService(
        ResourceRegistry resourceRegistry,
        HierarchicalRbacEvaluator rbacEvaluator,
        SecurityCredentialStore credentialStore,
        @Nullable TokenBroker tokenBroker
    ) {
        this.resourceRegistry = Objects.requireNonNull(resourceRegistry, "resourceRegistry must not be null");
        this.rbacEvaluator = Objects.requireNonNull(rbacEvaluator, "rbacEvaluator must not be null");
        this.credentialStore = Objects.requireNonNull(credentialStore, "credentialStore must not be null");
        this.tokenBroker = tokenBroker;
    }

    /**
     * Registers a new MCP Blueprint Definition.
     * ARN: arn:agentplatform:&lt;tenantId&gt;:mcp:def/&lt;defName&gt;
     */
    public ResourceObject registerDefinition(String tenantId, MCPDefinition def, ResourceAcl acl) {
        ResourceArn arn = ResourceArn.of(tenantId, "mcp", "def", def.name());
        Map<String, Object> spec = new HashMap<>();
        spec.put("description", def.description());
        spec.put("toolSchemas", def.toolSchemas());
        spec.putAll(def.metadata());

        ResourceObject obj = ResourceObject.create(
            arn,
            ResourceType.MCP_DEF,
            def.name(),
            null,
            acl,
            spec,
            Map.of("category", "mcp-blueprint")
        );
        resourceRegistry.register(obj);
        return obj;
    }

    /**
     * Deploys a concrete MCP Instance for a team and environment.
     * ARN: arn:agentplatform:&lt;tenantId&gt;:mcp:instance/&lt;teamGroup&gt;/&lt;environment&gt;/&lt;instanceName&gt;
     * Also automatically creates child {@link ResourceType#MCP_TOOL} objects for every tool schema in the blueprint.
     */
    public ResourceObject deployInstance(String tenantId, MCPInstance instance, ResourceAcl acl) {
        String resourcePath = instance.teamGroup() + "/" + instance.environment() + "/" + instance.instanceName();
        ResourceArn instanceArn = ResourceArn.of(tenantId, "mcp", "instance", resourcePath);

        // Fetch parent blueprint to extract tool schemas
        ResourceArn defArn = ResourceArn.of(tenantId, "mcp", "def", instance.definitionName());
        ResourceObject blueprint = resourceRegistry.get(defArn)
            .orElseThrow(() -> new IllegalArgumentException("MCP Definition blueprint not found: " + defArn));

        Map<String, Object> spec = new HashMap<>();
        spec.put("definitionName", instance.definitionName());
        spec.put("teamGroup", instance.teamGroup());
        spec.put("environment", instance.environment());
        spec.put("endpoint", instance.endpoint());
        spec.put("credentialKeyRef", instance.credentialKeyRef());
        spec.putAll(instance.config());

        ResourceObject instanceObj = ResourceObject.create(
            instanceArn,
            ResourceType.MCP_INSTANCE,
            instance.instanceName(),
            defArn,
            acl,
            spec,
            Map.of("team", instance.teamGroup(), "env", instance.environment())
        );
        resourceRegistry.register(instanceObj);

        // Register child MCP tools
        Object schemasRaw = blueprint.spec().get("toolSchemas");
        if (schemasRaw instanceof List<?> schemas) {
            for (Object item : schemas) {
                if (item instanceof MCPToolSchema tool) {
                    registerChildTool(tenantId, instanceArn, tool, acl);
                } else if (item instanceof Map<?, ?> toolMap) {
                    String name = String.valueOf(toolMap.get("name"));
                    Object descVal = toolMap.get("description");
                    String desc = descVal != null ? String.valueOf(descVal) : "";
                    boolean sensitive = Boolean.TRUE.equals(toolMap.get("sensitive"));
                    registerChildTool(tenantId, instanceArn, new MCPToolSchema(name, desc, Map.of(), sensitive), acl);
                }
            }
        }

        return instanceObj;
    }

    private void registerChildTool(String tenantId, ResourceArn instanceArn, MCPToolSchema tool, ResourceAcl parentAcl) {
        String toolResourcePath = instanceArn.resourcePath() + "/tool/" + tool.name();
        ResourceArn toolArn = ResourceArn.of(tenantId, "mcp", "instance", toolResourcePath);

        // Child tool inherits parent ACL by default; if tool is sensitive, add explicit deny for wildcards if needed
        Set<String> explicitDeny = tool.sensitive() ? Set.of("tool:unapproved_execute") : Set.of();
        ResourceAcl toolAcl = new ResourceAcl(
            parentAcl.primaryOwner(),
            parentAcl.ownerGroup(),
            List.of(),
            List.of(),
            true, // inherit from parent instance
            explicitDeny
        );

        ResourceObject toolObj = ResourceObject.create(
            toolArn,
            ResourceType.MCP_TOOL,
            tool.name(),
            instanceArn,
            toolAcl,
            Map.of("description", tool.description(), "sensitive", tool.sensitive(), "inputSchema", tool.inputSchema()),
            Map.of("toolName", tool.name())
        );
        resourceRegistry.register(toolObj);
    }

    /**
     * Resolves team-scoped credentials for an MCP instance invocation.
     * Looks up by GROUP hierarchy, then falls back to ORG or GLOBAL in SecurityCredentialStore.
     */
    public Optional<String> resolveInstanceCredential(String tenantId, ResourceArn instanceArn, UserPrincipal caller) {
        ResourceObject instance = resourceRegistry.get(instanceArn)
            .orElseThrow(() -> new IllegalArgumentException("Instance not found: " + instanceArn));

        String credKey = String.valueOf(instance.spec().get("credentialKeyRef"));
        String teamGroup = String.valueOf(instance.spec().get("teamGroup"));

        // 0. On-Behalf-Of (OBO) User-delegated OAuth token lookup
        if (caller.userId() != null && !caller.userId().isBlank()) {
            if (tokenBroker != null) {
                try {
                    String token = tokenBroker.getValidAccessToken(
                        caller.userId(),
                        credKey,
                        currentToken -> java.util.concurrent.CompletableFuture.completedFuture(currentToken)
                    ).getNow(null);
                    if (token != null && !token.isBlank()) {
                        return Optional.of(token);
                    }
                } catch (Exception ignored) {
                }
            }

            Optional<CredentialRecord> userCredOpt = credentialStore.getCredential(tenantId, "USER", caller.userId(), credKey);
            if (userCredOpt.isPresent()) {
                return Optional.of(userCredOpt.get().secretValue());
            }
        }

        // 1. Group-level lookup for team
        Optional<CredentialRecord> credOpt = credentialStore.getCredential(tenantId, "GROUP", teamGroup, credKey);
        if (credOpt.isPresent()) {
            return Optional.of(credOpt.get().secretValue());
        }

        // 2. Caller's group lookups
        for (String callerGroup : caller.groups()) {
            credOpt = credentialStore.getCredential(tenantId, "GROUP", callerGroup, credKey);
            if (credOpt.isPresent()) {
                return Optional.of(credOpt.get().secretValue());
            }
        }

        // 3. Fallback to GLOBAL/ORG
        credOpt = credentialStore.getCredential(tenantId, "GLOBAL", "default", credKey);
        return credOpt.map(CredentialRecord::secretValue);
    }

    /**
     * Evaluates whether a caller (and optional agent) is authorized to invoke a child tool.
     */
    public EvaluationResult authorizeToolInvocation(
        ResourceArn toolArn,
        UserPrincipal caller,
        @Nullable AgentPrincipal agent
    ) {
        ResourceObject tool = resourceRegistry.get(toolArn)
            .orElseThrow(() -> new IllegalArgumentException("Tool not found: " + toolArn));

        return rbacEvaluator.evaluate(
            caller,
            agent,
            "tool:execute",
            tool,
            resourceRegistry::get
        );
    }

    public List<ResourceObject> listDefinitions(String tenantId) {
        return resourceRegistry.listByType(tenantId, ResourceType.MCP_DEF);
    }

    public List<ResourceObject> listInstances(String tenantId, @Nullable String teamGroup) {
        List<ResourceObject> all = resourceRegistry.listByType(tenantId, ResourceType.MCP_INSTANCE);
        if (teamGroup == null) {
            return all;
        }
        return all.stream()
            .filter(i -> teamGroup.equals(i.spec().get("teamGroup")))
            .toList();
    }

    public List<ResourceObject> listInstanceTools(ResourceArn instanceArn) {
        return resourceRegistry.listByParent(instanceArn);
    }
}

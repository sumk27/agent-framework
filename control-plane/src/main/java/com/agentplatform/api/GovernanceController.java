package com.agentplatform.api;

import com.agentplatform.mcp.registry.MCPDefinition;
import com.agentplatform.mcp.registry.MCPInstance;
import com.agentplatform.mcp.registry.MCPRegistryService;
import com.agentplatform.mcp.registry.MCPToolSchema;
import com.agentplatform.rag.registry.VectorClusterDef;
import com.agentplatform.rag.registry.VectorCollectionDef;
import com.agentplatform.rag.registry.VectorDBRegistryService;
import com.agentplatform.rag.registry.VectorDatabaseDef;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.AgentPrincipal;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import com.agentplatform.security.resource.ResourceRegistry;
import com.agentplatform.security.resource.ResourceType;
import com.agentplatform.security.tokenbroker.TokenBroker;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Controller dedicated to Universal Resource Governance, MCP Registry, and
 * Vector Database Cluster/Database/Collection registry management.
 */
@RestController
@RequestMapping("/v1")
public class GovernanceController {

    private final ResourceRegistry resourceRegistry;
    private final HierarchicalRbacEvaluator rbacEvaluator;
    private final MCPRegistryService mcpRegistryService;
    private final VectorDBRegistryService vectorDBRegistryService;
    private final @Nullable TokenBroker tokenBroker;

    @org.springframework.beans.factory.annotation.Autowired
    public GovernanceController(
            ResourceRegistry resourceRegistry,
            HierarchicalRbacEvaluator rbacEvaluator,
            MCPRegistryService mcpRegistryService,
            VectorDBRegistryService vectorDBRegistryService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) @Nullable TokenBroker tokenBroker) {
        this.resourceRegistry = resourceRegistry;
        this.rbacEvaluator = rbacEvaluator;
        this.mcpRegistryService = mcpRegistryService;
        this.vectorDBRegistryService = vectorDBRegistryService;
        this.tokenBroker = tokenBroker;
    }

    public GovernanceController(
            ResourceRegistry resourceRegistry,
            HierarchicalRbacEvaluator rbacEvaluator,
            MCPRegistryService mcpRegistryService,
            VectorDBRegistryService vectorDBRegistryService) {
        this(resourceRegistry, rbacEvaluator, mcpRegistryService, vectorDBRegistryService, null);
    }

    // ==========================================
    // Delegated User Token Registration (OBO)
    // ==========================================

    public record RegisterUserTokenRequest(
            String userId,
            String targetService,
            String accessToken,
            @Nullable String refreshToken,
            long expiresInSeconds) {
    }

    /**
     * Registers a delegated user OAuth/access token into TokenBroker for On-Behalf-Of (OBO) execution.
     */
    @PostMapping("/auth/tokens/user")
    public ResponseEntity<?> registerUserToken(@RequestBody RegisterUserTokenRequest req) {
        if (tokenBroker == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "TokenBroker unavailable"));
        }
        java.time.Instant expiresAt = java.time.Instant.now().plusSeconds(req.expiresInSeconds() > 0 ? req.expiresInSeconds() : 3600);
        String refresh = req.refreshToken() != null ? req.refreshToken() : "";
        tokenBroker.registerToken(req.userId(), req.targetService(), req.accessToken(), refresh, expiresAt);
        return ResponseEntity.ok(Map.of(
                "status", "TOKEN_REGISTERED",
                "userId", req.userId(),
                "targetService", req.targetService(),
                "expiresAt", expiresAt.toString()));
    }

    // ==========================================
    // Universal Resource Governance Endpoints
    // ==========================================

    public record RegisterResourceRequest(
            String arn,
            String type,
            String name,
            @Nullable String parentArn,
            ResourceAcl acl,
            @Nullable Map<String, Object> spec,
            @Nullable Map<String, String> tags) {
    }

    @PostMapping("/resources")
    public ResponseEntity<ResourceObject> registerResource(@RequestBody RegisterResourceRequest req) {
        ResourceArn arn = ResourceArn.parse(req.arn());
        ResourceType type = ResourceType.valueOf(req.type().toUpperCase(Locale.ROOT));
        ResourceArn parentArn = req.parentArn() != null ? ResourceArn.parse(req.parentArn()) : null;
        ResourceObject obj = ResourceObject.create(
                arn, type, req.name(), parentArn, req.acl(),
                req.spec() != null ? req.spec() : Map.of(),
                req.tags() != null ? req.tags() : Map.of());
        resourceRegistry.register(obj);
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    @GetMapping("/resources/{arn}")
    public ResponseEntity<?> getResource(@PathVariable("arn") String arnStr) {
        ResourceArn arn = ResourceArn.parse(arnStr);
        var objOpt = resourceRegistry.get(arn);
        if (objOpt.isPresent()) {
            return ResponseEntity.ok(objOpt.get());
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "RESOURCE_NOT_FOUND", "arn", arnStr));
    }

    @GetMapping("/resources")
    public ResponseEntity<List<ResourceObject>> listResources(
            @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenantId,
            @RequestParam(value = "type", required = false) @Nullable String typeStr) {
        if (typeStr != null && !typeStr.isBlank()) {
            ResourceType type = ResourceType.valueOf(typeStr.toUpperCase(Locale.ROOT));
            return ResponseEntity.ok(resourceRegistry.listByType(tenantId, type));
        }
        return ResponseEntity.ok(resourceRegistry.listByTenant(tenantId));
    }

    public record EvaluateAuthRequest(
            String userId,
            String tenantId,
            List<String> groups,
            boolean isSystemAdmin,
            @Nullable String agentArn,
            @Nullable List<String> agentAllowedActions,
            @Nullable List<String> agentAllowedResources,
            String targetArn,
            String action) {
    }

    @PostMapping("/auth/evaluate")
    public ResponseEntity<EvaluationResult> evaluateAuth(@RequestBody EvaluateAuthRequest req) {
        UserPrincipal caller = new UserPrincipal(req.userId(), req.tenantId(), req.groups(), req.isSystemAdmin());
        AgentPrincipal agent = null;
        if (req.agentArn() != null) {
            agent = new AgentPrincipal(
                    ResourceArn.parse(req.agentArn()),
                    req.agentAllowedActions() != null ? Set.copyOf(req.agentAllowedActions()) : Set.of(),
                    req.agentAllowedResources() != null ? Set.copyOf(req.agentAllowedResources()) : Set.of(),
                    req.groups());
        }
        ResourceArn targetArn = ResourceArn.parse(req.targetArn());
        ResourceObject target = resourceRegistry.get(targetArn)
                .orElseThrow(() -> new IllegalArgumentException("Target resource not found: " + targetArn));

        EvaluationResult result = rbacEvaluator.evaluate(caller, agent, req.action(), target, resourceRegistry::get);
        return ResponseEntity.ok(result);
    }

    // ==========================================
    // Dedicated MCP Registry Endpoints
    // ==========================================

    public record RegisterMcpDefRequest(
            String tenantId,
            String name,
            String description,
            List<MCPToolSchema> toolSchemas,
            @Nullable Map<String, Object> metadata,
            ResourceAcl acl) {
    }

    @PostMapping("/mcp/definitions")
    public ResponseEntity<ResourceObject> registerMcpDefinition(@RequestBody RegisterMcpDefRequest req) {
        MCPDefinition def = new MCPDefinition(
                req.name(),
                req.description(),
                req.toolSchemas(),
                req.metadata() != null ? req.metadata() : Map.of());
        ResourceObject obj = mcpRegistryService.registerDefinition(req.tenantId(), def, req.acl());
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    @GetMapping("/mcp/definitions")
    public ResponseEntity<List<ResourceObject>> listMcpDefinitions(
            @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenantId) {
        return ResponseEntity.ok(mcpRegistryService.listDefinitions(tenantId));
    }

    public record DeployMcpInstanceRequest(
            String tenantId,
            String instanceName,
            String definitionName,
            String teamGroup,
            String environment,
            String endpoint,
            String credentialKeyRef,
            @Nullable Map<String, Object> config,
            ResourceAcl acl) {
    }

    @PostMapping("/mcp/instances")
    public ResponseEntity<ResourceObject> deployMcpInstance(@RequestBody DeployMcpInstanceRequest req) {
        MCPInstance instance = new MCPInstance(
                req.instanceName(),
                req.definitionName(),
                req.teamGroup(),
                req.environment(),
                req.endpoint(),
                req.credentialKeyRef(),
                req.config() != null ? req.config() : Map.of());
        ResourceObject obj = mcpRegistryService.deployInstance(req.tenantId(), instance, req.acl());
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    @GetMapping("/mcp/instances")
    public ResponseEntity<List<ResourceObject>> listMcpInstances(
            @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenantId,
            @RequestParam(value = "teamGroup", required = false) @Nullable String teamGroup) {
        return ResponseEntity.ok(mcpRegistryService.listInstances(tenantId, teamGroup));
    }

    @GetMapping("/mcp/instances/{arn}/tools")
    public ResponseEntity<List<ResourceObject>> listInstanceTools(@PathVariable("arn") String instanceArnStr) {
        ResourceArn instanceArn = ResourceArn.parse(instanceArnStr);
        return ResponseEntity.ok(mcpRegistryService.listInstanceTools(instanceArn));
    }

    public record InvokeMcpToolApiRequest(
            String tenantId,
            String toolArn,
            String userId,
            List<String> userGroups,
            @Nullable String agentArn,
            @Nullable Map<String, Object> arguments) {
    }

    @PostMapping("/mcp/instances/invoke")
    public ResponseEntity<?> invokeMcpTool(@RequestBody InvokeMcpToolApiRequest req) {
        ResourceArn toolArn = ResourceArn.parse(req.toolArn());
        UserPrincipal caller = new UserPrincipal(req.userId(), req.tenantId(), req.userGroups(), false);
        AgentPrincipal agent = req.agentArn() != null
                ? new AgentPrincipal(ResourceArn.parse(req.agentArn()), Set.of("tool:*"), Set.of("*"), req.userGroups())
                : null;

        EvaluationResult authResult = mcpRegistryService.authorizeToolInvocation(toolArn, caller, agent);
        if (!authResult.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", "AUTHORIZATION_DENIED",
                    "reason", authResult.reason()));
        }

        ResourceArn instanceArn = toolArn.parentArn();
        Optional<String> secretOpt = instanceArn != null
                ? mcpRegistryService.resolveInstanceCredential(req.tenantId(), instanceArn, caller)
                : Optional.empty();

        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "toolArn", req.toolArn(),
                "authorized", true,
                "credentialResolved", secretOpt.isPresent(),
                "matchedRule", authResult.matchedRule() != null ? authResult.matchedRule() : "ALLOWED"));
    }

    // ==========================================
    // Dedicated Vector DB Registry Endpoints
    // ==========================================

    public record RegisterVectorClusterRequest(
            String tenantId,
            String clusterName,
            String engineType,
            String endpoint,
            @Nullable Map<String, Object> connectionConfig,
            ResourceAcl acl) {
    }

    @PostMapping("/vectordb/clusters")
    public ResponseEntity<ResourceObject> registerVectorCluster(@RequestBody RegisterVectorClusterRequest req) {
        VectorClusterDef def = new VectorClusterDef(
                req.clusterName(),
                req.engineType(),
                req.endpoint(),
                req.connectionConfig() != null ? req.connectionConfig() : Map.of());
        ResourceObject obj = vectorDBRegistryService.registerCluster(req.tenantId(), def, req.acl());
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    @GetMapping("/vectordb/clusters")
    public ResponseEntity<List<ResourceObject>> listVectorClusters(
            @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenantId) {
        return ResponseEntity.ok(vectorDBRegistryService.listClusters(tenantId));
    }

    public record CreateVectorDbRequest(
            String tenantId,
            String clusterName,
            String databaseName,
            @Nullable Map<String, Object> config,
            ResourceAcl acl,
            String userId,
            List<String> userGroups) {
    }

    @PostMapping("/vectordb/databases")
    public ResponseEntity<ResourceObject> createVectorDatabase(@RequestBody CreateVectorDbRequest req) {
        UserPrincipal caller = new UserPrincipal(req.userId(), req.tenantId(), req.userGroups(), false);
        VectorDatabaseDef def = new VectorDatabaseDef(
                req.clusterName(),
                req.databaseName(),
                req.config() != null ? req.config() : Map.of());
        ResourceObject obj = vectorDBRegistryService.createDatabase(req.tenantId(), def, req.acl(), caller);
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    public record CreateVectorCollRequest(
            String tenantId,
            String clusterName,
            String databaseName,
            String collectionName,
            int dimension,
            String distanceMetric,
            @Nullable Map<String, Object> indexConfig,
            ResourceAcl acl,
            String userId,
            List<String> userGroups) {
    }

    @PostMapping("/vectordb/collections")
    public ResponseEntity<ResourceObject> createVectorCollection(@RequestBody CreateVectorCollRequest req) {
        UserPrincipal caller = new UserPrincipal(req.userId(), req.tenantId(), req.userGroups(), false);
        VectorCollectionDef def = new VectorCollectionDef(
                req.clusterName(),
                req.databaseName(),
                req.collectionName(),
                req.dimension(),
                req.distanceMetric(),
                req.indexConfig() != null ? req.indexConfig() : Map.of());
        ResourceObject obj = vectorDBRegistryService.createCollection(req.tenantId(), def, req.acl(), caller);
        return ResponseEntity.status(HttpStatus.CREATED).body(obj);
    }

    public record EvaluateVectorOpRequest(
            String collectionArn,
            String action,
            String userId,
            String tenantId,
            List<String> userGroups) {
    }

    @PostMapping("/vectordb/evaluate")
    public ResponseEntity<EvaluationResult> evaluateVectorOp(@RequestBody EvaluateVectorOpRequest req) {
        UserPrincipal caller = new UserPrincipal(req.userId(), req.tenantId(), req.userGroups(), false);
        ResourceArn collArn = ResourceArn.parse(req.collectionArn());
        EvaluationResult res = vectorDBRegistryService.authorizeOperation(collArn, caller, null, req.action());
        return ResponseEntity.ok(res);
    }
}

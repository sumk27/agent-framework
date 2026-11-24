package com.agentplatform.catalog;

import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.spec.model.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enterprise Central Catalog Service.
 * Provides hierarchical catalog discovery, registration, and upfront load-time resolution
 * of Tools, MCPs, and Model Classes (Inherit & Override overlay) across tenants and environments.
 */
@Service
public class ToolCatalogService {

    private static final Logger log = LoggerFactory.getLogger(ToolCatalogService.class);
    private final ObjectMapper yamlMapper;
    private final OpenApiToolGenerator openApiGenerator;

    private final Map<String, LocalToolDef> localToolsByRef = new ConcurrentHashMap<>();
    private final Map<String, MCPDef> mcpsByRef = new ConcurrentHashMap<>();
    private final Map<String, HttpToolDef> httpToolsByRef = new ConcurrentHashMap<>();
    private final Map<String, ModelClassDef> modelsByRef = new ConcurrentHashMap<>();

    public ToolCatalogService() {
        this(new ObjectMapper(new YAMLFactory()));
    }

    public ToolCatalogService(ObjectMapper yamlMapper) {
        this.yamlMapper = yamlMapper;
        this.openApiGenerator = new OpenApiToolGenerator(yamlMapper, new ObjectMapper());
        registerBuiltInTools();
        scanDirectorySilently(Path.of("catalog"));
        scanDirectorySilently(Path.of("../catalog"));
    }

    private void registerBuiltInTools() {
        LocalToolDef readScratch = new LocalToolDef(
            "read_scratch",
            null,
            null,
            "Reads a paged line slice of an oversized tool output that was spilled to ephemeral scratch storage",
            Map.of(
                "scratch_ref", Map.of("type", "string", "description", "Scratch storage reference URI"),
                "offset", Map.of("type", "integer", "description", "Zero-based starting line offset"),
                "limit", Map.of("type", "integer", "description", "Number of lines to read (default 50)")
            ),
            false,
            10,
            null
        );
        registerLocalTool("default-tenant", readScratch, "1.0.0");
    }

    /**
     * Registers a model class into the catalog under multiple reference aliases.
     */
    public void registerModelClass(String tenantId, String name, ModelClassDef model, @Nullable String version) {
        String ver = (version == null || version.isBlank()) ? "1.0.0" : version;
        modelsByRef.put(name, model);
        modelsByRef.put(name.toLowerCase(Locale.ROOT), model);
        modelsByRef.put(name.toLowerCase(Locale.ROOT).replace('_', '-'), model);
        modelsByRef.put("catalog:" + name, model);
        modelsByRef.put("catalog:models/" + name, model);
        modelsByRef.put("catalog/models/" + name + ".yaml", model);

        String modelArn = ResourceArn.of(tenantId, "model", "class", name + ":" + ver).toArnString();
        modelsByRef.put(modelArn, model);
        log.info("Registered catalog model class '{}' with ARN: {}", name, modelArn);
    }

    /**
     * Resolves a model class by name, relative path, catalog: prefix, or canonical ARN.
     */
    public Optional<ModelClassDef> resolveModelClass(String tenantId, String ref) {
        ModelClassDef direct = modelsByRef.get(ref);
        if (direct != null) {
            return Optional.of(direct);
        }

        String cleaned = ref.replaceFirst("^catalog:models/", "")
            .replaceFirst("^catalog:", "")
            .replaceFirst("^models/", "")
            .replaceAll("\\.ya?ml$", "");

        ModelClassDef byCleaned = modelsByRef.get(cleaned);
        if (byCleaned != null) {
            return Optional.of(byCleaned);
        }

        String kebab = cleaned.toLowerCase(Locale.ROOT).replace('_', '-');
        ModelClassDef byKebab = modelsByRef.get(kebab);
        if (byKebab != null) {
            return Optional.of(byKebab);
        }

        String modelArn = ResourceArn.of(tenantId, "model", "class", cleaned + ":1.0.0").toArnString();
        return Optional.ofNullable(modelsByRef.get(modelArn));
    }

    /**
     * Registers a local Python tool into the catalog under multiple reference aliases.
     */
    public void registerLocalTool(String tenantId, LocalToolDef tool, @Nullable String version) {
        String ver = (version == null || version.isBlank()) ? "1.0.0" : version;
        String name = tool.name();
        localToolsByRef.put(name, tool);
        localToolsByRef.put("catalog:" + name, tool);
        localToolsByRef.put("catalog/tools/" + name + ".yaml", tool);

        String toolArn = ResourceArn.forTool(tenantId, name, ver).toArnString();
        localToolsByRef.put(toolArn, tool);
        log.info("Registered catalog local tool '{}' with ARN: {}", name, toolArn);
    }

    /**
     * Registers an MCP server integration into the catalog under multiple reference aliases.
     */
    public void registerMcp(String tenantId, MCPDef mcp, @Nullable String version) {
        String name = mcp.name();
        mcpsByRef.put(name, mcp);
        mcpsByRef.put("mcp:" + name, mcp);
        mcpsByRef.put("catalog/mcps/" + name + ".yaml", mcp);

        String mcpArn = ResourceArn.forMcp(tenantId, name).toArnString();
        mcpsByRef.put(mcpArn, mcp);
        log.info("Registered catalog MCP '{}' with ARN: {}", name, mcpArn);
    }

    /**
     * Registers a declarative HTTP/REST tool into the catalog.
     */
    public void registerHttpTool(String tenantId, HttpToolDef tool, @Nullable String version) {
        String ver = (version == null || version.isBlank()) ? "1.0.0" : version;
        String name = tool.name();
        httpToolsByRef.put(name, tool);
        httpToolsByRef.put("http:" + name, tool);
        httpToolsByRef.put("catalog:" + name, tool);

        String toolArn = ResourceArn.of(tenantId, "tool", "http", name + ":" + ver).toArnString();
        httpToolsByRef.put(toolArn, tool);
        log.info("Registered catalog HTTP tool '{}' with ARN: {}", name, toolArn);
    }

    /**
     * Registers a declarative HTTP tool synthesized from OpenAPI with all computed aliases and ARNs.
     */
    public void registerHttpToolWithAliases(String tenantId, HttpToolDef tool, String arn, List<String> aliases) {
        httpToolsByRef.put(tool.name(), tool);
        httpToolsByRef.put(arn, tool);
        for (String alias : aliases) {
            httpToolsByRef.put(alias, tool);
        }
        log.info("Registered OpenAPI HTTP tool '{}' with ARN: {} and aliases: {}", tool.name(), arn, aliases);
    }

    /**
     * Dynamically imports an OpenAPI YAML/JSON specification, generating HttpToolDefs with
     * unified parameters schemas, automatic canonical ARNs, and intelligent approval gates.
     */
    public OpenApiToolGenerator.OpenApiGenerationResult importOpenApi(
        String tenantId,
        String apiName,
        String content,
        @Nullable String baseUrlOverride,
        @Nullable String authCredentialKeyRef
    ) throws IOException {
        OpenApiToolGenerator.OpenApiGenerationResult result = openApiGenerator.generateFromSpec(
            content, apiName, baseUrlOverride, authCredentialKeyRef, tenantId
        );
        for (OpenApiToolGenerator.GeneratedToolRecord rec : result.tools()) {
            registerHttpToolWithAliases(tenantId, rec.toolDef(), rec.arn(), rec.aliases());
        }
        return result;
    }

    /**
     * Resolves a local Python tool by name, relative path, catalog: prefix, or canonical ARN.
     */
    public Optional<LocalToolDef> resolveLocalTool(String tenantId, String ref) {
        LocalToolDef direct = localToolsByRef.get(ref);
        if (direct != null) {
            return Optional.of(direct);
        }

        String cleaned = ref.replaceFirst("^catalog:", "").replaceFirst("^tools/", "").replaceAll("\\.ya?ml$", "");
        LocalToolDef byCleaned = localToolsByRef.get(cleaned);
        if (byCleaned != null) {
            return Optional.of(byCleaned);
        }

        String toolArn = ResourceArn.forTool(tenantId, cleaned, "1.0.0").toArnString();
        return Optional.ofNullable(localToolsByRef.get(toolArn));
    }

    /**
     * Resolves an MCP server integration by name, mcp: prefix, or canonical ARN.
     */
    public Optional<MCPDef> resolveMcp(String tenantId, String ref) {
        MCPDef direct = mcpsByRef.get(ref);
        if (direct != null) {
            return Optional.of(direct);
        }

        String cleaned = ref.replaceFirst("^mcp:", "").replaceFirst("^mcps/", "").replaceAll("\\.ya?ml$", "");
        MCPDef byCleaned = mcpsByRef.get(cleaned);
        if (byCleaned != null) {
            return Optional.of(byCleaned);
        }

        String mcpArn = ResourceArn.forMcp(tenantId, cleaned).toArnString();
        return Optional.ofNullable(mcpsByRef.get(mcpArn));
    }

    /**
     * Resolves a declarative HTTP tool by name, http: prefix, primary alias, or canonical ARN.
     */
    public Optional<HttpToolDef> resolveHttpTool(String tenantId, String ref) {
        HttpToolDef direct = httpToolsByRef.get(ref);
        if (direct != null) {
            return Optional.of(direct);
        }

        String cleaned = ref.replaceFirst("^http:", "")
            .replaceFirst("^catalog:", "")
            .replaceFirst("^tools/", "")
            .replaceAll("\\.ya?ml$", "");

        HttpToolDef byCleaned = httpToolsByRef.get(cleaned);
        if (byCleaned != null) {
            return Optional.of(byCleaned);
        }

        String toolArn = ResourceArn.of(tenantId, "tool", "http", cleaned + ":1.0.0").toArnString();
        return Optional.ofNullable(httpToolsByRef.get(toolArn));
    }

    /**
     * Resolves an entire candidate AgentSpec upfront at load time.
     * Merges catalog baselines into model class overlays and expands tool catalog references
     * into fully self-contained, immutable collections so that serving requires zero runtime computation.
     */
    public AgentSpec resolveSpec(AgentSpec rawSpec, String tenantId) {
        // 1. Resolve Model Classes (Inherit & Override overlay)
        Map<String, ModelClassDef> resolvedModelClasses = new HashMap<>();
        for (Map.Entry<String, ModelClassDef> entry : rawSpec.modelClasses().entrySet()) {
            String className = entry.getKey();
            ModelClassDef modelDef = entry.getValue();

            String ref = modelDef.ref();
            if (ref == null || ref.isBlank()) {
                if (modelDef.provider() == null || modelDef.provider().isBlank()) {
                    ref = className;
                }
            }

            if (ref != null && !ref.isBlank()) {
                Optional<ModelClassDef> baselineOpt = resolveModelClass(tenantId, ref);
                if (baselineOpt.isPresent()) {
                    modelDef = modelDef.mergeWithBaseline(baselineOpt.get());
                }
            }
            resolvedModelClasses.put(className, modelDef);
        }

        // 2. Resolve Tools from Catalog
        List<LocalToolDef> resolvedLocal = new ArrayList<>(rawSpec.tools().local());
        List<MCPDef> resolvedMcps = new ArrayList<>(rawSpec.tools().mcp());
        List<HttpToolDef> resolvedHttp = new ArrayList<>(rawSpec.tools().http());

        Set<String> existingLocalNames = new HashSet<>();
        for (LocalToolDef lt : resolvedLocal) existingLocalNames.add(lt.name());
        Set<String> existingMcpNames = new HashSet<>();
        for (MCPDef mcp : resolvedMcps) existingMcpNames.add(mcp.name());
        Set<String> existingHttpNames = new HashSet<>();
        for (HttpToolDef ht : resolvedHttp) existingHttpNames.add(ht.name());

        // Expand tools from tools.catalog list
        for (String catRef : rawSpec.tools().catalog()) {
            resolveToolIntoCollections(tenantId, catRef, resolvedLocal, resolvedMcps, resolvedHttp, existingLocalNames, existingMcpNames, existingHttpNames);
        }

        // Expand tools referenced in steps if not already in local collections
        for (StepDef step : rawSpec.steps()) {
            for (String stepToolRef : step.tools()) {
                if (!existingLocalNames.contains(stepToolRef) && !existingMcpNames.contains(stepToolRef) && !existingHttpNames.contains(stepToolRef)) {
                    resolveToolIntoCollections(tenantId, stepToolRef, resolvedLocal, resolvedMcps, resolvedHttp, existingLocalNames, existingMcpNames, existingHttpNames);
                }
            }
        }

        ToolCollectionDef resolvedTools = new ToolCollectionDef(
            resolvedLocal, resolvedMcps, resolvedHttp, rawSpec.tools().catalog()
        );

        return new AgentSpec(
            rawSpec.apiVersion(),
            rawSpec.kind(),
            rawSpec.metadata(),
            rawSpec.instructions(),
            rawSpec.inputSchema(),
            rawSpec.rbac(),
            resolvedModelClasses,
            rawSpec.steps(),
            rawSpec.caching(),
            rawSpec.compaction(),
            resolvedTools,
            rawSpec.verification(),
            rawSpec.telemetry(),
            rawSpec.hooks(),
            rawSpec.schedule(),
            rawSpec.executionMode()
        );
    }

    private void resolveToolIntoCollections(
        String tenantId,
        String ref,
        List<LocalToolDef> localList,
        List<MCPDef> mcpList,
        List<HttpToolDef> httpList,
        Set<String> localNames,
        Set<String> mcpNames,
        Set<String> httpNames
    ) {
        Optional<LocalToolDef> localOpt = resolveLocalTool(tenantId, ref);
        if (localOpt.isPresent() && localNames.add(localOpt.get().name())) {
            localList.add(localOpt.get());
            return;
        }

        Optional<MCPDef> mcpOpt = resolveMcp(tenantId, ref);
        if (mcpOpt.isPresent() && mcpNames.add(mcpOpt.get().name())) {
            mcpList.add(mcpOpt.get());
            return;
        }

        Optional<HttpToolDef> httpOpt = resolveHttpTool(tenantId, ref);
        if (httpOpt.isPresent() && httpNames.add(httpOpt.get().name())) {
            httpList.add(httpOpt.get());
        }
    }

    /**
     * Scans and loads tool, MCP, and model class declarations from a filesystem catalog directory.
     */
    public void loadFromDirectory(Path catalogDir) throws IOException {
        if (!Files.exists(catalogDir)) {
            return;
        }

        try (var stream = Files.walk(catalogDir)) {
            stream.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).forEach(path -> {
                try {
                    String content = Files.readString(path);
                    JsonNode root = yamlMapper.readTree(content);
                    if (root == null) {
                        return;
                    }

                    // Autonomous OpenAPI specification import
                    if (root.has("openapi") || root.has("swagger")) {
                        String apiName = path.getFileName().toString().replaceAll("\\.ya?ml$", "").replaceAll("\\.json$", "");
                        importOpenApi("default-tenant", apiName, content, null, null);
                        return;
                    }

                    if (!root.has("kind")) {
                        return;
                    }

                    String kind = root.get("kind").asText();
                    String name = root.path("metadata").path("name").asText();
                    String version = root.path("metadata").path("version").asText("1.0.0");
                    String desc = root.path("metadata").path("description").asText("");
                    JsonNode specNode = root.path("spec");

                    if ("ToolSpec".equalsIgnoreCase(kind) && !name.isBlank()) {
                        String entrypoint = specNode.path("entrypoint").asText(null);
                        String inlineCode = specNode.path("inlineCode").asText(null);
                        String healthCheck = specNode.path("healthCheckEntrypoint").asText(null);
                        boolean requireApproval = specNode.path("requireApproval").asBoolean(false);
                        int timeout = specNode.path("timeoutSeconds").asInt(30);

                        Map<String, Object> params = Map.of();
                        if (specNode.has("inputSchema")) {
                            params = yamlMapper.convertValue(specNode.get("inputSchema"), new TypeReference<Map<String, Object>>() {});
                        }

                        LocalToolDef tool = new LocalToolDef(
                            name, entrypoint, inlineCode, desc, params, requireApproval, timeout, healthCheck
                        );
                        registerLocalTool("default-tenant", tool, version);
                    } else if ("MCPSpec".equalsIgnoreCase(kind) && !name.isBlank()) {
                        String scope = specNode.path("scope").asText("global");
                        String transport = specNode.path("transport").asText("sse");
                        String url = specNode.path("url").asText(null);
                        String command = specNode.path("command").asText(null);
                        String healthPath = specNode.path("healthCheckPath").asText("/health");
                        boolean requireAuthForHealth = specNode.path("requireAuthForHealth").asBoolean(false);
                        boolean requireApproval = specNode.path("requireApproval").asBoolean(false);

                        List<String> scopes = List.of();
                        if (specNode.has("requiredScopes")) {
                            scopes = yamlMapper.convertValue(specNode.get("requiredScopes"), new TypeReference<List<String>>() {});
                        }

                        MCPDef mcp = new MCPDef(
                            name, scope, transport, command, url, Map.of(), scopes, requireApproval, healthPath, requireAuthForHealth
                        );
                        registerMcp("default-tenant", mcp, version);
                    } else if ("ModelClassSpec".equalsIgnoreCase(kind) && !name.isBlank()) {
                        String provider = specNode.path("provider").asText("openai");
                        String modelName = specNode.path("modelName").asText("gpt-4o-mini");
                        double temperature = specNode.path("temperature").asDouble(0.1);
                        Double topP = specNode.has("topP") ? specNode.path("topP").asDouble() : 1.0;
                        Integer maxTokens = specNode.has("maxTokens") ? specNode.path("maxTokens").asInt() : 2048;
                        String baseUrl = specNode.path("baseUrl").asText(null);
                        String apiKeyRef = specNode.path("apiKeyRef").asText(null);

                        List<String> fallbacks = List.of();
                        if (specNode.has("fallbackChain")) {
                            fallbacks = yamlMapper.convertValue(specNode.get("fallbackChain"), new TypeReference<List<String>>() {});
                        }

                        ModelClassDef model = new ModelClassDef(
                            provider, modelName, temperature, topP, maxTokens, fallbacks, apiKeyRef, baseUrl, null
                        );
                        registerModelClass("default-tenant", name, model, version);
                    }
                } catch (Exception e) {
                    log.warn("Failed to parse catalog resource from {}: {}", path, e.getMessage());
                }
            });
        }
    }

    public List<LocalToolDef> getAllLocalTools() {
        return List.copyOf(new HashSet<>(localToolsByRef.values()));
    }

    public List<MCPDef> getAllMcps() {
        return List.copyOf(new HashSet<>(mcpsByRef.values()));
    }

    public List<HttpToolDef> getAllHttpTools() {
        return List.copyOf(new HashSet<>(httpToolsByRef.values()));
    }

    public List<ModelClassDef> getAllModelClasses() {
        return List.copyOf(new HashSet<>(modelsByRef.values()));
    }

    private void scanDirectorySilently(Path dir) {
        try {
            loadFromDirectory(dir);
        } catch (Exception ignored) {
            // Silently skip if catalog directory is not present in execution root
        }
    }
}

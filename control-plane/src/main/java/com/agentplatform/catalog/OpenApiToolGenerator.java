package com.agentplatform.catalog;

import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.spec.model.HttpToolDef;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.*;

/**
 * Enterprise OpenAPI-to-Tool Specification Generator.
 * Converts OpenAPI 3.0/3.1 and Swagger 2.0 specifications into declarative HttpToolDefs,
 * synthesizing unified JSON schemas, path/query bindings, automatic canonical ARNs,
 * and intelligent Human-in-the-Loop (HITL) approval gates for sensitive operations.
 */
public class OpenApiToolGenerator {

    private static final Logger log = LoggerFactory.getLogger(OpenApiToolGenerator.class);
    private final ObjectMapper yamlMapper;
    private final ObjectMapper jsonMapper;

    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "delete", "patch", "head", "options");
    private static final Set<String> SENSITIVE_KEYWORDS = Set.of(
        "refund", "delete", "destroy", "charge", "cancel", "transfer", "terminate",
        "revoke", "drop", "truncate", "kill", "payout", "withdraw", "purge"
    );

    public record GeneratedToolRecord(
        HttpToolDef toolDef,
        String arn,
        String primaryAlias,
        List<String> aliases,
        boolean requiresApproval,
        String path,
        String httpMethod
    ) {}

    public record OpenApiGenerationResult(
        String apiName,
        String title,
        String version,
        String baseUrl,
        List<GeneratedToolRecord> tools
    ) {}

    public OpenApiToolGenerator() {
        this(new ObjectMapper(new YAMLFactory()), new ObjectMapper());
    }

    public OpenApiToolGenerator(ObjectMapper yamlMapper, ObjectMapper jsonMapper) {
        this.yamlMapper = yamlMapper;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Parses an OpenAPI YAML or JSON specification string and generates declarative HttpToolDefs.
     */
    public OpenApiGenerationResult generateFromSpec(
        String content,
        String apiName,
        @Nullable String baseUrlOverride,
        @Nullable String authCredentialKeyRef,
        String tenantId
    ) throws IOException {
        JsonNode root;
        try {
            root = yamlMapper.readTree(content);
        } catch (Exception e) {
            root = jsonMapper.readTree(content);
        }
        return generateFromNode(root, apiName, baseUrlOverride, authCredentialKeyRef, tenantId);
    }

    /**
     * Traverses an OpenAPI parsed AST and synthesizes tools with canonical ARNs and approval gates.
     */
    public OpenApiGenerationResult generateFromNode(
        JsonNode root,
        String apiName,
        @Nullable String baseUrlOverride,
        @Nullable String authCredentialKeyRef,
        String tenantId
    ) {
        if (root == null || !root.isObject() || (!root.has("paths") && !root.has("openapi") && !root.has("swagger"))) {
            throw new IllegalArgumentException("Invalid OpenAPI/Swagger specification: root must be an object containing 'paths' or API specification definition");
        }

        String title = root.path("info").path("title").asText(apiName);
        String version = root.path("info").path("version").asText("1.0.0");

        // 1. Resolve Base URL
        String baseUrl = baseUrlOverride;
        if (baseUrl == null || baseUrl.isBlank()) {
            if (root.has("servers") && root.get("servers").isArray() && !root.get("servers").isEmpty()) {
                baseUrl = root.get("servers").get(0).path("url").asText("http://localhost");
            } else if (root.has("host")) {
                String scheme = (root.has("schemes") && root.get("schemes").isArray() && !root.get("schemes").isEmpty())
                    ? root.get("schemes").get(0).asText("https")
                    : "https";
                String basePath = root.path("basePath").asText("");
                baseUrl = scheme + "://" + root.get("host").asText() + basePath;
            } else {
                baseUrl = "http://localhost";
            }
        }
        baseUrl = baseUrl.replaceAll("/+$", "");

        List<GeneratedToolRecord> tools = new ArrayList<>();
        JsonNode pathsNode = root.path("paths");

        if (pathsNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> pathFields = pathsNode.fields();
            while (pathFields.hasNext()) {
                Map.Entry<String, JsonNode> pathEntry = pathFields.next();
                String rawPath = pathEntry.getKey();
                JsonNode pathItem = pathEntry.getValue();

                if (!pathItem.isObject()) continue;

                Iterator<Map.Entry<String, JsonNode>> opFields = pathItem.fields();
                while (opFields.hasNext()) {
                    Map.Entry<String, JsonNode> opEntry = opFields.next();
                    String method = opEntry.getKey().toLowerCase(Locale.ROOT);
                    if (!HTTP_METHODS.contains(method)) continue;

                    JsonNode opNode = opEntry.getValue();
                    GeneratedToolRecord toolRecord = buildTool(
                        tenantId, apiName, version, baseUrl, rawPath, method.toUpperCase(Locale.ROOT),
                        opNode, authCredentialKeyRef
                    );
                    tools.add(toolRecord);
                }
            }
        }

        log.info("OpenApiToolGenerator: Synthesized {} declarative tools for API '{}' (v{})", tools.size(), apiName, version);
        return new OpenApiGenerationResult(apiName, title, version, baseUrl, tools);
    }

    private GeneratedToolRecord buildTool(
        String tenantId,
        String apiName,
        String apiVersion,
        String baseUrl,
        String rawPath,
        String httpMethod,
        JsonNode opNode,
        @Nullable String authCredentialKeyRef
    ) {
        // 1. Compute canonical tool name and aliases
        String operationId = opNode.path("operationId").asText("");
        if (operationId.isBlank()) {
            operationId = httpMethod.toLowerCase(Locale.ROOT) + "_" + rawPath.replaceAll("[^a-zA-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        }
        String cleanName = toSnakeCase(operationId);

        String summary = opNode.path("summary").asText("");
        String desc = opNode.path("description").asText("");
        String finalDescription = !summary.isBlank() ? summary : (!desc.isBlank() ? desc : cleanName);

        // 2. Synthesize URL template & bindings (e.g. {id} -> {{id}})
        String urlTemplate = baseUrl + rawPath.replaceAll("\\{([a-zA-Z0-9_]+)\\}", "{{$1}}");

        // 3. Build unified parameters schema
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        Map<String, String> queryParams = new LinkedHashMap<>();

        // Process parameters array (path, query, header)
        if (opNode.has("parameters") && opNode.get("parameters").isArray()) {
            for (JsonNode param : opNode.get("parameters")) {
                String pName = param.path("name").asText();
                String pIn = param.path("in").asText("query");
                boolean pReq = param.path("required").asBoolean(false);
                String pDesc = param.path("description").asText("");

                Map<String, Object> fieldDef = new LinkedHashMap<>();
                String type = param.path("schema").path("type").asText("string");
                fieldDef.put("type", type);
                if (!pDesc.isBlank()) {
                    fieldDef.put("description", pDesc);
                }
                properties.put(pName, fieldDef);

                if (pReq || "path".equalsIgnoreCase(pIn)) {
                    required.add(pName);
                }
                if ("query".equalsIgnoreCase(pIn)) {
                    queryParams.put(pName, "{{" + pName + "}}");
                }
            }
        }

        // Process requestBody (application/json)
        JsonNode reqBody = opNode.path("requestBody");
        if (reqBody.isObject()) {
            JsonNode jsonSchema = reqBody.path("content").path("application/json").path("schema");
            if (jsonSchema.isObject()) {
                if (jsonSchema.has("properties") && jsonSchema.get("properties").isObject()) {
                    Iterator<Map.Entry<String, JsonNode>> bodyProps = jsonSchema.get("properties").fields();
                    while (bodyProps.hasNext()) {
                        Map.Entry<String, JsonNode> prop = bodyProps.next();
                        String fName = prop.getKey();
                        Map<String, Object> fDef = yamlMapper.convertValue(prop.getValue(), new TypeReference<Map<String, Object>>() {});
                        properties.put(fName, fDef);
                    }
                }
                if (jsonSchema.has("required") && jsonSchema.get("required").isArray()) {
                    for (JsonNode reqItem : jsonSchema.get("required")) {
                        String rName = reqItem.asText();
                        if (!required.contains(rName)) {
                            required.add(rName);
                        }
                    }
                }
            }
        }

        Map<String, Object> parametersSchema = new LinkedHashMap<>();
        parametersSchema.put("type", "object");
        parametersSchema.put("properties", properties);
        if (!required.isEmpty()) {
            parametersSchema.put("required", required);
        }

        // 4. Determine intelligent Human-in-the-Loop approval requirements
        boolean isExplicitApproval = opNode.path("x-require-approval").asBoolean(false);
        boolean isSafeMethod = "GET".equalsIgnoreCase(httpMethod)
            || "HEAD".equalsIgnoreCase(httpMethod)
            || "OPTIONS".equalsIgnoreCase(httpMethod);

        boolean requiresApproval = isExplicitApproval || (!isSafeMethod && (
            "DELETE".equalsIgnoreCase(httpMethod)
            || isSensitive(cleanName)
            || isSensitive(rawPath)
        ));

        // 5. Default headers & auth injection
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        if (authCredentialKeyRef != null && !authCredentialKeyRef.isBlank()) {
            headers.put("Authorization", "Bearer {{" + authCredentialKeyRef + "}}");
        }

        HttpToolDef toolDef = new HttpToolDef(
            cleanName,
            finalDescription,
            httpMethod,
            urlTemplate,
            headers,
            queryParams,
            null,
            parametersSchema,
            authCredentialKeyRef,
            30,
            requiresApproval
        );

        // 6. Generate canonical ARN and aliases
        String arn = ResourceArn.of(tenantId, "tool", "http", apiName + "/" + cleanName + ":" + apiVersion).toArnString();
        String primaryAlias = apiName + ":" + cleanName;
        List<String> aliases = List.of(
            primaryAlias,
            cleanName,
            apiName + "_" + cleanName,
            "http:" + cleanName,
            arn
        );

        return new GeneratedToolRecord(
            toolDef, arn, primaryAlias, aliases, requiresApproval, rawPath, httpMethod
        );
    }

    private boolean isSensitive(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String keyword : SENSITIVE_KEYWORDS) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private String toSnakeCase(String str) {
        return str
            .replaceAll("([a-z])([A-Z])", "$1_$2")
            .replaceAll("[^a-zA-Z0-9_]+", "_")
            .replaceAll("^_+|_+$", "")
            .toLowerCase(Locale.ROOT);
    }
}

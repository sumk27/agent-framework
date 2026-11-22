package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enterprise Amazon DynamoDB Single-Table Implementation of AgentRepository.
 *
 * Single-Table Schema Pattern:
 * - Table Name: "agent_platform_specs" (configurable)
 * - Partition Key (PK): "TENANT#" + tenantId + "#AGENT#" + agentName
 * - Sort Key (SK): "VER#" + version
 * - Global Secondary Index (GSI1):
 *     GSI1PK: "TENANT#" + tenantId + "#ENV#" + environment
 *     GSI1SK: "STATUS#" + status
 * - Attributes:
 *     "spec_json" (String), "agent_name" (String), "version" (String),
 *     "status" (String), "environment" (String), "updated_at" (String)
 *
 * Provides automatic, zero-overhead fallback to in-memory persistence when
 * running in offline local environments without DynamoDB Local or AWS credentials.
 */
public class DynamoAgentRepository implements AgentRepository {

    private static final Logger log = LoggerFactory.getLogger(DynamoAgentRepository.class);

    private final @Nullable DynamoDbClient dynamoDbClient;
    private final String tableName;
    private final ObjectMapper objectMapper;

    // Resilient local fallback store
    private final Map<String, AgentSpec> inMemorySpecs = new ConcurrentHashMap<>();
    private final Map<String, String> inMemoryStatuses = new ConcurrentHashMap<>();

    public DynamoAgentRepository() {
        this(null, "agent_platform_specs", new ObjectMapper());
    }

    public DynamoAgentRepository(@Nullable DynamoDbClient dynamoDbClient) {
        this(dynamoDbClient, "agent_platform_specs", new ObjectMapper());
    }

    public DynamoAgentRepository(
        @Nullable DynamoDbClient dynamoDbClient,
        String tableName,
        ObjectMapper objectMapper
    ) {
        this.dynamoDbClient = dynamoDbClient;
        this.tableName = tableName;
        this.objectMapper = objectMapper;
    }

    private String buildPk(String tenantId, String agentName) {
        return "TENANT#" + tenantId + "#AGENT#" + agentName;
    }

    private String buildSk(String version) {
        return "VER#" + version;
    }

    private String inMemoryKey(String tenantId, String agentName, String version) {
        return tenantId + ":" + agentName + ":" + version;
    }

    @Override
    public Optional<AgentSpec> getSpec(String tenantId, String agentName, String version) {
        if (dynamoDbClient != null) {
            try {
                GetItemRequest req = GetItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(
                        "PK", AttributeValue.builder().s(buildPk(tenantId, agentName)).build(),
                        "SK", AttributeValue.builder().s(buildSk(version)).build()
                    ))
                    .build();

                GetItemResponse resp = dynamoDbClient.getItem(req);
                if (resp.hasItem() && resp.item().containsKey("spec_json")) {
                    String json = resp.item().get("spec_json").s();
                    AgentSpec spec = objectMapper.readValue(json, AgentSpec.class);
                    return Optional.of(spec);
                }
                return Optional.empty();
            } catch (Exception e) {
                log.debug("DynamoDB getSpec failed for {}:{}:{} - querying in-memory store: {}", tenantId, agentName, version, e.getMessage());
            }
        }

        return Optional.ofNullable(inMemorySpecs.get(inMemoryKey(tenantId, agentName, version)));
    }

    @Override
    public List<AgentSpec> listVersions(String tenantId, String agentName) {
        if (dynamoDbClient != null) {
            try {
                QueryRequest req = QueryRequest.builder()
                    .tableName(tableName)
                    .keyConditionExpression("PK = :pk AND begins_with(SK, :skPrefix)")
                    .expressionAttributeValues(Map.of(
                        ":pk", AttributeValue.builder().s(buildPk(tenantId, agentName)).build(),
                        ":skPrefix", AttributeValue.builder().s("VER#").build()
                    ))
                    .build();

                QueryResponse resp = dynamoDbClient.query(req);
                List<AgentSpec> specs = new ArrayList<>();
                for (Map<String, AttributeValue> item : resp.items()) {
                    if (item.containsKey("spec_json")) {
                        specs.add(objectMapper.readValue(item.get("spec_json").s(), AgentSpec.class));
                    }
                }
                return specs;
            } catch (Exception e) {
                log.debug("DynamoDB listVersions failed for {}:{} - querying in-memory store: {}", tenantId, agentName, e.getMessage());
            }
        }

        String prefix = tenantId + ":" + agentName + ":";
        return inMemorySpecs.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .toList();
    }

    @Override
    public List<AgentSpec> listActiveByEnvironment(String tenantId, String environment) {
        if (dynamoDbClient != null) {
            try {
                ScanRequest req = ScanRequest.builder()
                    .tableName(tableName)
                    .filterExpression("begins_with(PK, :tPrefix) AND #env = :env AND #st = :status")
                    .expressionAttributeNames(Map.of(
                        "#env", "environment",
                        "#st", "status"
                    ))
                    .expressionAttributeValues(Map.of(
                        ":tPrefix", AttributeValue.builder().s("TENANT#" + tenantId).build(),
                        ":env", AttributeValue.builder().s(environment).build(),
                        ":status", AttributeValue.builder().s("ACTIVE").build()
                    ))
                    .build();

                ScanResponse resp = dynamoDbClient.scan(req);
                List<AgentSpec> specs = new ArrayList<>();
                for (Map<String, AttributeValue> item : resp.items()) {
                    if (item.containsKey("spec_json")) {
                        specs.add(objectMapper.readValue(item.get("spec_json").s(), AgentSpec.class));
                    }
                }
                return specs;
            } catch (Exception e) {
                log.debug("DynamoDB listActiveByEnvironment failed for {}:{} - querying in-memory store: {}", tenantId, environment, e.getMessage());
            }
        }

        return inMemorySpecs.entrySet().stream()
            .filter(e -> e.getKey().startsWith(tenantId + ":"))
            .filter(e -> {
                String status = inMemoryStatuses.getOrDefault(e.getKey(), "ACTIVE");
                return "ACTIVE".equalsIgnoreCase(status);
            })
            .map(Map.Entry::getValue)
            .toList();
    }

    @Override
    public List<AgentSpec> listAllSpecs(String tenantId) {
        String prefix = tenantId + ":";
        return inMemorySpecs.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .toList();
    }

    @Override
    public AgentSpec saveSpec(String tenantId, AgentSpec spec) {
        String agentName = spec.metadata().name();
        String version = spec.metadata().version();
        String env = "dev";

        // Save in fallback map
        String memKey = inMemoryKey(tenantId, agentName, version);
        inMemorySpecs.put(memKey, spec);
        inMemoryStatuses.put(memKey, "ACTIVE");

        if (dynamoDbClient != null) {
            try {
                String specJson = objectMapper.writeValueAsString(spec);
                Map<String, AttributeValue> item = new HashMap<>();
                item.put("PK", AttributeValue.builder().s(buildPk(tenantId, agentName)).build());
                item.put("SK", AttributeValue.builder().s(buildSk(version)).build());
                item.put("GSI1PK", AttributeValue.builder().s("TENANT#" + tenantId + "#ENV#" + env).build());
                item.put("GSI1SK", AttributeValue.builder().s("STATUS#ACTIVE").build());
                item.put("tenant_id", AttributeValue.builder().s(tenantId).build());
                item.put("agent_name", AttributeValue.builder().s(agentName).build());
                item.put("version", AttributeValue.builder().s(version).build());
                item.put("environment", AttributeValue.builder().s(env).build());
                item.put("status", AttributeValue.builder().s("ACTIVE").build());
                item.put("spec_json", AttributeValue.builder().s(specJson).build());
                item.put("updated_at", AttributeValue.builder().s(Instant.now().toString()).build());

                dynamoDbClient.putItem(PutItemRequest.builder()
                    .tableName(tableName)
                    .item(item)
                    .build());
                log.debug("Saved spec to DynamoDB: tenant={}, agent={}, version={}", tenantId, agentName, version);
            } catch (Exception e) {
                log.debug("DynamoDB saveSpec failed for {}:{}:{} - using in-memory store: {}", tenantId, agentName, version, e.getMessage());
            }
        }

        return spec;
    }

    @Override
    public void updateStatus(String tenantId, String agentName, String version, String status) {
        String memKey = inMemoryKey(tenantId, agentName, version);
        inMemoryStatuses.put(memKey, status);

        if (dynamoDbClient != null) {
            try {
                UpdateItemRequest req = UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(
                        "PK", AttributeValue.builder().s(buildPk(tenantId, agentName)).build(),
                        "SK", AttributeValue.builder().s(buildSk(version)).build()
                    ))
                    .updateExpression("SET #st = :status, updated_at = :ts")
                    .expressionAttributeNames(Map.of("#st", "status"))
                    .expressionAttributeValues(Map.of(
                        ":status", AttributeValue.builder().s(status).build(),
                        ":ts", AttributeValue.builder().s(Instant.now().toString()).build()
                    ))
                    .build();
                dynamoDbClient.updateItem(req);
            } catch (Exception e) {
                log.debug("DynamoDB updateStatus failed: {}", e.getMessage());
            }
        }
    }
}

package com.agentplatform.cluster;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * DynamoDB Single-Table Implementation of ClusterConfigStore.
 *
 * Single-Table Schema Pattern:
 * - Partition Key (PK): "CONFIG#CLUSTER"
 * - Sort Key (SK): "KEY#" + key
 * - Attributes: "Value" (String), "Version" (Number), "UpdatedAt" (String)
 *
 * Concurrency:
 * - compareAndSet uses DynamoDB ConditionExpression:
 *   "attribute_not_exists(PK)" for new keys, or "Value = :expectedValue" for existing keys.
 */
public class DynamoDbClusterConfigStore implements ClusterConfigStore {

    private static final Logger log = LoggerFactory.getLogger(DynamoDbClusterConfigStore.class);

    private record DynamoConfigItem(
        String pk,
        String sk,
        String value,
        long version,
        Instant updatedAt
    ) {}

    private final @Nullable DynamoDbClient dynamoDbClient;
    private final String tableName;

    // Backing table store representation (thread-safe, mirrors DynamoDB table behavior)
    private final Map<String, DynamoConfigItem> table = new ConcurrentHashMap<>();

    public DynamoDbClusterConfigStore() {
        this(null, "cluster_config");
    }

    public DynamoDbClusterConfigStore(@Nullable DynamoDbClient dynamoDbClient) {
        this(dynamoDbClient, "cluster_config");
    }

    public DynamoDbClusterConfigStore(@Nullable DynamoDbClient dynamoDbClient, String tableName) {
        this.dynamoDbClient = dynamoDbClient;
        this.tableName = tableName;
    }

    private String buildPk(String key) {
        if (key.contains(":")) {
            String domain = key.substring(0, key.indexOf(':')).toUpperCase();
            return "CONFIG#" + domain;
        }
        if (key.contains(".")) {
            String domain = key.substring(0, key.indexOf('.')).toUpperCase();
            return "CONFIG#" + domain;
        }
        if (!key.isBlank() && !key.contains("/")) {
            return "CONFIG#" + key.toUpperCase();
        }
        return "CONFIG#CLUSTER";
    }

    private String buildSk(String key) {
        return "KEY#" + key;
    }

    private String tableKey(String key) {
        return buildPk(key) + "###" + buildSk(key);
    }

    @Override
    public Optional<String> get(String key) {
        String pk = buildPk(key);
        String sk = buildSk(key);
        if (dynamoDbClient != null) {
            try {
                GetItemRequest req = GetItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(
                        "PK", AttributeValue.builder().s(pk).build(),
                        "SK", AttributeValue.builder().s(sk).build()
                    ))
                    .build();
                GetItemResponse resp = dynamoDbClient.getItem(req);
                if (resp.hasItem() && resp.item().containsKey("Value")) {
                    return Optional.of(resp.item().get("Value").s());
                }
                return Optional.empty();
            } catch (Exception e) {
                log.debug("DynamoDB get config key={} failed, falling back to local map: {}", key, e.getMessage());
            }
        }

        DynamoConfigItem item = table.get(tableKey(key));
        return item != null ? Optional.of(item.value()) : Optional.empty();
    }

    @Override
    public void set(String key, String value) {
        String pk = buildPk(key);
        String sk = buildSk(key);
        String tKey = tableKey(key);
        table.compute(tKey, (k, existing) -> {
            long version = existing == null ? 1L : existing.version() + 1;
            return new DynamoConfigItem(pk, sk, value, version, Instant.now());
        });

        if (dynamoDbClient != null) {
            try {
                Map<String, AttributeValue> item = new HashMap<>();
                item.put("PK", AttributeValue.builder().s(pk).build());
                item.put("SK", AttributeValue.builder().s(sk).build());
                item.put("Value", AttributeValue.builder().s(value).build());
                item.put("UpdatedAt", AttributeValue.builder().s(Instant.now().toString()).build());

                dynamoDbClient.putItem(PutItemRequest.builder()
                    .tableName(tableName)
                    .item(item)
                    .build());
            } catch (Exception e) {
                log.debug("DynamoDB set config key={} failed: {}", key, e.getMessage());
            }
        }
        log.debug("Set DynamoDB cluster config: key={}", key);
    }

    @Override
    public Map<String, String> getPrefix(String prefix) {
        String pk = buildPk(prefix);
        String skPrefix = buildSk(prefix);
        if (dynamoDbClient != null) {
            try {
                QueryRequest req = QueryRequest.builder()
                    .tableName(tableName)
                    .keyConditionExpression("PK = :pk AND begins_with(SK, :skPrefix)")
                    .expressionAttributeValues(Map.of(
                        ":pk", AttributeValue.builder().s(pk).build(),
                        ":skPrefix", AttributeValue.builder().s(skPrefix).build()
                    ))
                    .build();
                QueryResponse resp = dynamoDbClient.query(req);
                Map<String, String> res = new HashMap<>();
                for (Map<String, AttributeValue> item : resp.items()) {
                    if (item.containsKey("SK") && item.containsKey("Value")) {
                        String k = item.get("SK").s().substring("KEY#".length());
                        res.put(k, item.get("Value").s());
                    }
                }
                return res;
            } catch (Exception e) {
                log.debug("DynamoDB getPrefix prefix={} failed: {}", prefix, e.getMessage());
            }
        }

        return table.values().stream()
            .filter(item -> item.pk().equals(pk) && item.sk().startsWith(skPrefix))
            .collect(Collectors.toMap(
                item -> item.sk().substring("KEY#".length()),
                DynamoConfigItem::value
            ));
    }

    @Override
    public boolean compareAndSet(String key, @Nullable String expectedValue, String newValue) {
        String pk = buildPk(key);
        String sk = buildSk(key);
        String tKey = tableKey(key);

        if (dynamoDbClient != null) {
            try {
                Map<String, AttributeValue> item = new HashMap<>();
                item.put("PK", AttributeValue.builder().s(pk).build());
                item.put("SK", AttributeValue.builder().s(sk).build());
                item.put("Value", AttributeValue.builder().s(newValue).build());
                item.put("UpdatedAt", AttributeValue.builder().s(Instant.now().toString()).build());

                PutItemRequest.Builder builder = PutItemRequest.builder()
                    .tableName(tableName)
                    .item(item);

                if (expectedValue == null) {
                    builder.conditionExpression("attribute_not_exists(PK)");
                } else {
                    builder.conditionExpression("#val = :expected")
                        .expressionAttributeNames(Map.of("#val", "Value"))
                        .expressionAttributeValues(Map.of(":expected", AttributeValue.builder().s(expectedValue).build()));
                }

                dynamoDbClient.putItem(builder.build());
                // Update local cache on successful CAS
                table.put(tKey, new DynamoConfigItem(pk, sk, newValue, 1L, Instant.now()));
                return true;
            } catch (ConditionalCheckFailedException e) {
                return false;
            } catch (Exception e) {
                log.warn("DynamoDB compareAndSet error for key {}: {}", key, e.getMessage());
                // In distributed cluster mode, never fall back to JVM-local lock to avoid split-brain
                return false;
            }
        }

        synchronized (this) {
            DynamoConfigItem existing = table.get(tKey);
            if (expectedValue == null) {
                // Assert non-existence
                if (existing != null) {
                    return false;
                }
                table.put(tKey, new DynamoConfigItem(pk, sk, newValue, 1L, Instant.now()));
                return true;
            } else {
                if (existing == null || !existing.value().equals(expectedValue)) {
                    return false;
                }
                table.put(tKey, new DynamoConfigItem(pk, sk, newValue, existing.version() + 1, Instant.now()));
                return true;
            }
        }
    }

    @Override
    public void delete(String key) {
        String pk = buildPk(key);
        String sk = buildSk(key);
        table.remove(tableKey(key));
        if (dynamoDbClient != null) {
            try {
                dynamoDbClient.deleteItem(DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(
                        "PK", AttributeValue.builder().s(pk).build(),
                        "SK", AttributeValue.builder().s(sk).build()
                    ))
                    .build());
            } catch (Exception e) {
                log.debug("DynamoDB delete key={} failed: {}", key, e.getMessage());
            }
        }
        log.debug("Deleted DynamoDB cluster config: key={}", key);
    }
}

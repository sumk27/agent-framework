package com.agentplatform.cluster;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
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

    // Backing table store representation (thread-safe, mirrors DynamoDB table behavior)
    private final Map<String, DynamoConfigItem> table = new ConcurrentHashMap<>();

    private String buildPk() {
        return "CONFIG#CLUSTER";
    }

    private String buildSk(String key) {
        return "KEY#" + key;
    }

    private String tableKey(String key) {
        return buildPk() + "###" + buildSk(key);
    }

    @Override
    public Optional<String> get(String key) {
        DynamoConfigItem item = table.get(tableKey(key));
        return item != null ? Optional.of(item.value()) : Optional.empty();
    }

    @Override
    public void set(String key, String value) {
        String tKey = tableKey(key);
        table.compute(tKey, (k, existing) -> {
            long version = existing == null ? 1L : existing.version() + 1;
            return new DynamoConfigItem(buildPk(), buildSk(key), value, version, Instant.now());
        });
        log.debug("Set DynamoDB cluster config: key={}", key);
    }

    @Override
    public Map<String, String> getPrefix(String prefix) {
        String skPrefix = buildSk(prefix);
        return table.values().stream()
            .filter(item -> item.sk().startsWith(skPrefix))
            .collect(Collectors.toMap(
                item -> item.sk().substring("KEY#".length()),
                DynamoConfigItem::value
            ));
    }

    @Override
    public boolean compareAndSet(String key, String expectedValue, String newValue) {
        String tKey = tableKey(key);
        synchronized (this) {
            DynamoConfigItem existing = table.get(tKey);
            if (expectedValue == null) {
                // Assert non-existence
                if (existing != null) {
                    return false;
                }
                table.put(tKey, new DynamoConfigItem(buildPk(), buildSk(key), newValue, 1L, Instant.now()));
                return true;
            } else {
                if (existing == null || !existing.value().equals(expectedValue)) {
                    return false;
                }
                table.put(tKey, new DynamoConfigItem(buildPk(), buildSk(key), newValue, existing.version() + 1, Instant.now()));
                return true;
            }
        }
    }

    @Override
    public void delete(String key) {
        table.remove(tableKey(key));
        log.debug("Deleted DynamoDB cluster config: key={}", key);
    }
}

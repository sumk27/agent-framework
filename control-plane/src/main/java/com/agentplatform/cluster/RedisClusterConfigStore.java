package com.agentplatform.cluster;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Distributed Redis implementation of ClusterConfigStore.
 * Enables synchronized GitOps branches, production version heads, and atomic CAS locks
 * across all control plane instances in the cluster.
 */
public class RedisClusterConfigStore implements ClusterConfigStore {

    private static final Logger log = LoggerFactory.getLogger(RedisClusterConfigStore.class);
    private static final String KEY_PREFIX = "cluster_config:";

    private final StatefulRedisConnection<String, String> connection;
    private final RedisCommands<String, String> syncCommands;

    public RedisClusterConfigStore(StatefulRedisConnection<String, String> connection) {
        this.connection = connection;
        this.syncCommands = connection.sync();
    }

    private String redisKey(String key) {
        return KEY_PREFIX + key;
    }

    @Override
    public Optional<String> get(String key) {
        try {
            String val = syncCommands.get(redisKey(key));
            return Optional.ofNullable(val);
        } catch (Exception e) {
            log.warn("RedisClusterConfigStore get failed for key {}: {}", key, e.getMessage(), e);
            return Optional.empty();
        }
    }

    @Override
    public void set(String key, String value) {
        try {
            syncCommands.set(redisKey(key), value);
            log.debug("RedisClusterConfigStore set: key={}", key);
        } catch (Exception e) {
            log.warn("RedisClusterConfigStore set failed for key {}: {}", key, e.getMessage(), e);
        }
    }

    @Override
    public Map<String, String> getPrefix(String prefix) {
        Map<String, String> results = new HashMap<>();
        try {
            ScanArgs scanArgs = ScanArgs.Builder.matches(redisKey(prefix) + "*").limit(250);
            KeyScanCursor<String> cursor = syncCommands.scan(scanArgs);
            while (cursor != null) {
                List<String> keys = cursor.getKeys();
                if (keys != null && !keys.isEmpty()) {
                    for (String k : keys) {
                        String val = syncCommands.get(k);
                        if (val != null) {
                            String cleanKey = k.substring(KEY_PREFIX.length());
                            results.put(cleanKey, val);
                        }
                    }
                }
                if (cursor.isFinished()) {
                    break;
                }
                cursor = syncCommands.scan(cursor, scanArgs);
            }
        } catch (Exception e) {
            log.warn("RedisClusterConfigStore getPrefix failed for prefix {}: {}", prefix, e.getMessage(), e);
        }
        return results;
    }

    @Override
    public boolean compareAndSet(String key, @Nullable String expectedValue, String newValue) {
        String rKey = redisKey(key);
        try {
            if (expectedValue == null) {
                // Assert non-existence: SET NX
                SetArgs args = SetArgs.Builder.nx();
                if (key.startsWith("evt:dedup:")) {
                    args.ex(86400); // 24-hour TTL for event deduplication keys to prevent cluster memory exhaustion
                }
                String res = syncCommands.set(rKey, newValue, args);
                return "OK".equalsIgnoreCase(res);
            } else {
                // Atomic Compare-And-Set via Lua script
                String lua = "local current = redis.call('get', KEYS[1]); " +
                             "if current == ARGV[1] then " +
                             "  redis.call('set', KEYS[1], ARGV[2]); " +
                             "  return 1; " +
                             "else " +
                             "  return 0; " +
                             "end";
                Long outcome = syncCommands.eval(
                    lua,
                    ScriptOutputType.INTEGER,
                    new String[]{rKey},
                    expectedValue,
                    newValue
                );
                return outcome != null && outcome == 1L;
            }
        } catch (Exception e) {
            log.warn("RedisClusterConfigStore CAS failed for key {}: {}", key, e.getMessage(), e);
            return false;
        }
    }

    @Override
    public void delete(String key) {
        try {
            syncCommands.del(redisKey(key));
        } catch (Exception e) {
            log.warn("RedisClusterConfigStore delete failed for key {}: {}", key, e.getMessage(), e);
        }
    }
}

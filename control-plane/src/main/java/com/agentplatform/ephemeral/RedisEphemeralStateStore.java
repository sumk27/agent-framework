package com.agentplatform.ephemeral;

import io.lettuce.core.RedisClient;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Optional;

/**
 * Redis Implementation of EphemeralStateStore (Supports Standalone and Redis Cluster).
 * Follows Redis Core skill guidelines:
 * - Lowercase, colon-separated key hierarchies:
 *     "session:{sessionId}:agent:{agentName}:version"
 *     "lock:mutex:{userId}:{service}"
 *     "cache:prefix:{hash}"
 * - Atomic distributed lock / singleflight via SET NX EX.
 * - Millisecond/second TTL expiry.
 */
public class RedisEphemeralStateStore implements EphemeralStateStore {

    private static final Logger log = LoggerFactory.getLogger(RedisEphemeralStateStore.class);

    private final StatefulRedisConnection<String, String> connection;
    private final RedisCommands<String, String> syncCommands;

    public RedisEphemeralStateStore(RedisClient redisClient) {
        this.connection = redisClient.connect();
        this.syncCommands = connection.sync();
    }

    public RedisEphemeralStateStore(StatefulRedisConnection<String, String> connection) {
        this.connection = connection;
        this.syncCommands = connection.sync();
    }

    private String sessionKey(String sessionId, String agentName) {
        return "session:" + sessionId + ":agent:" + agentName + ":version";
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        try {
            syncCommands.set(key, value, SetArgs.Builder.ex(ttl.toSeconds()));
        } catch (Exception e) {
            log.warn("Redis SET failed for key {}: {}", key, e.getMessage(), e);
        }
    }

    @Override
    public Optional<String> get(String key) {
        try {
            String val = syncCommands.get(key);
            return Optional.ofNullable(val);
        } catch (Exception e) {
            log.warn("Redis GET failed for key {}: {}", key, e.getMessage(), e);
            return Optional.empty();
        }
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        try {
            String result = syncCommands.set(key, value, SetArgs.Builder.nx().ex(ttl.toSeconds()));
            return "OK".equalsIgnoreCase(result);
        } catch (Exception e) {
            log.warn("Redis SET NX failed for key {}: {}", key, e.getMessage(), e);
            return false;
        }
    }

    @Override
    public void delete(String key) {
        try {
            syncCommands.del(key);
        } catch (Exception e) {
            log.warn("Redis DEL failed for key {}: {}", key, e.getMessage(), e);
        }
    }

    @Override
    public Optional<String> getSessionPinnedVersion(String sessionId, String agentName) {
        return get(sessionKey(sessionId, agentName));
    }

    @Override
    public void pinSessionVersion(String sessionId, String agentName, String version, Duration ttl) {
        set(sessionKey(sessionId, agentName), version, ttl);
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (Exception e) {
            log.warn("Error closing Redis connection: {}", e.getMessage(), e);
        }
    }
}

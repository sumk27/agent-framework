package com.agentplatform.cluster;

import io.lettuce.core.api.StatefulRedisConnection;
import org.jspecify.annotations.Nullable;

/**
 * Holder for distributed Redis connection.
 * Guarantees explicit Spring Bean dependency resolution across cluster components.
 */
public record RedisClientProvider(@Nullable StatefulRedisConnection<String, String> connection) {

    public boolean isConnected() {
        return connection != null;
    }

    public StatefulRedisConnection<String, String> connection() {
        if (connection == null) {
            throw new IllegalStateException("Redis is not connected");
        }
        return connection;
    }
}

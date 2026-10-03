package com.agentplatform.ephemeral;

import java.time.Duration;
import java.util.Optional;

/**
 * Interface-Driven Ephemeral State Store.
 * Segregates high-throughput, non-durable transient state (session leases,
 * singleflight mutexes, rate-limiting counters, and prefix caches) to Redis Cluster,
 * keeping durable storage (DynamoDB/Postgres) unburdened by high-churn ephemeral keys.
 */
public interface EphemeralStateStore extends AutoCloseable {

    /**
     * Sets a key with TTL expiration.
     */
    void set(String key, String value, Duration ttl);

    /**
     * Retrieves a key.
     */
    Optional<String> get(String key);

    /**
     * Atomically sets a key only if it does not already exist (e.g. Redis SET NX EX).
     * Used for distributed locking and singleflight token refresh serialization.
     */
    boolean setIfAbsent(String key, String value, Duration ttl);

    /**
     * Deletes an ephemeral key.
     */
    void delete(String key);

    /**
     * Retrieves the pinned version for an in-flight session lease.
     */
    Optional<String> getSessionPinnedVersion(String sessionId, String agentName);

    /**
     * Pins an active session to a spec version with lease expiration.
     */
    void pinSessionVersion(String sessionId, String agentName, String version, Duration ttl);

    @Override
    default void close() {
        // Default no-op
    }
}

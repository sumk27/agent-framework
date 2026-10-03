package com.agentplatform.cluster;

import java.util.Map;
import java.util.Optional;

/**
 * Interface-Driven Cluster Configuration Store.
 * Provides distributed consensus and key-value configuration across cluster nodes,
 * backed by DynamoDB (optimistic locking) or etcd (revisions).
 */
public interface ClusterConfigStore {

    /**
     * Gets a configuration value by key.
     */
    Optional<String> get(String key);

    /**
     * Sets a configuration value unconditionally.
     */
    void set(String key, String value);

    /**
     * Retrieves all key-value pairs matching a given prefix.
     */
    Map<String, String> getPrefix(String prefix);

    /**
     * Atomically updates a key only if its current value matches expectedValue (Compare-And-Set).
     *
     * @param key the config key
     * @param expectedValue expected current value (or null if asserting non-existence)
     * @param newValue the new value to write
     * @return true if update succeeded, false if condition failed
     */
    boolean compareAndSet(String key, String expectedValue, String newValue);

    /**
     * Deletes a configuration key.
     */
    void delete(String key);
}

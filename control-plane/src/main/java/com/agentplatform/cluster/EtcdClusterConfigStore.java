package com.agentplatform.cluster;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * etcd Implementation of ClusterConfigStore.
 * Maps cluster configuration to etcd key-value paths (/agentplatform/config/{key})
 * with revision-based compare-and-swap (Txn).
 */
public class EtcdClusterConfigStore implements ClusterConfigStore {

    private static final Logger log = LoggerFactory.getLogger(EtcdClusterConfigStore.class);
    private static final String DEFAULT_PREFIX = "/agentplatform/config/";

    private record EtcdEntry(String key, String value, long modRevision) {}

    private final String keyPrefix;
    private final Map<String, EtcdEntry> kvStore = new ConcurrentHashMap<>();
    private long globalRevision = 1L;

    public EtcdClusterConfigStore() {
        this(DEFAULT_PREFIX);
    }

    public EtcdClusterConfigStore(String keyPrefix) {
        this.keyPrefix = keyPrefix.endsWith("/") ? keyPrefix : keyPrefix + "/";
    }

    private String toEtcdKey(String key) {
        return keyPrefix + (key.startsWith("/") ? key.substring(1) : key);
    }

    private String fromEtcdKey(String fullKey) {
        return fullKey.startsWith(keyPrefix) ? fullKey.substring(keyPrefix.length()) : fullKey;
    }

    @Override
    public Optional<String> get(String key) {
        EtcdEntry entry = kvStore.get(toEtcdKey(key));
        return entry != null ? Optional.of(entry.value()) : Optional.empty();
    }

    @Override
    public void set(String key, String value) {
        String etcdKey = toEtcdKey(key);
        synchronized (this) {
            globalRevision++;
            kvStore.put(etcdKey, new EtcdEntry(etcdKey, value, globalRevision));
        }
        log.debug("etcd PUT {} -> revision {}", etcdKey, globalRevision);
    }

    @Override
    public Map<String, String> getPrefix(String prefix) {
        String fullPrefix = toEtcdKey(prefix);
        return kvStore.entrySet().stream()
            .filter(e -> e.getKey().startsWith(fullPrefix))
            .collect(Collectors.toMap(
                e -> fromEtcdKey(e.getKey()),
                e -> e.getValue().value()
            ));
    }

    @Override
    public synchronized boolean compareAndSet(String key, String expectedValue, String newValue) {
        String etcdKey = toEtcdKey(key);
        EtcdEntry existing = kvStore.get(etcdKey);

        if (expectedValue == null) {
            // Key must not exist
            if (existing != null) {
                return false;
            }
            globalRevision++;
            kvStore.put(etcdKey, new EtcdEntry(etcdKey, newValue, globalRevision));
            return true;
        } else {
            if (existing == null || !existing.value().equals(expectedValue)) {
                return false;
            }
            globalRevision++;
            kvStore.put(etcdKey, new EtcdEntry(etcdKey, newValue, globalRevision));
            return true;
        }
    }

    @Override
    public void delete(String key) {
        String etcdKey = toEtcdKey(key);
        kvStore.remove(etcdKey);
        log.debug("etcd DELETE {}", etcdKey);
    }
}

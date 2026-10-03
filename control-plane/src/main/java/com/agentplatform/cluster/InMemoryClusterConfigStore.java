package com.agentplatform.cluster;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-Memory Implementation of ClusterConfigStore for local development and tests.
 */
public class InMemoryClusterConfigStore implements ClusterConfigStore {

    private final Map<String, String> store = new ConcurrentHashMap<>();

    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(store.get(key));
    }

    @Override
    public void set(String key, String value) {
        store.put(key, value);
    }

    @Override
    public Map<String, String> getPrefix(String prefix) {
        return store.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @Override
    public synchronized boolean compareAndSet(String key, String expectedValue, String newValue) {
        if (expectedValue == null) {
            return store.putIfAbsent(key, newValue) == null;
        } else {
            return store.replace(key, expectedValue, newValue);
        }
    }

    @Override
    public void delete(String key) {
        store.remove(key);
    }
}

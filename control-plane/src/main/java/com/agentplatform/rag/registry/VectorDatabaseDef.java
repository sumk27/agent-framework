package com.agentplatform.rag.registry;

import java.util.Map;
import java.util.Objects;

/**
 * Definition of a logical database inside a Vector Cluster.
 */
public record VectorDatabaseDef(
    String clusterName,
    String databaseName,
    Map<String, Object> config
) {
    public VectorDatabaseDef {
        Objects.requireNonNull(clusterName, "clusterName must not be null");
        Objects.requireNonNull(databaseName, "databaseName must not be null");
        config = config != null ? Map.copyOf(config) : Map.of();
    }
}

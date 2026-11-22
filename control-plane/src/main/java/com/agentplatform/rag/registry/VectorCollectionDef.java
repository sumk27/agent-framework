package com.agentplatform.rag.registry;

import java.util.Map;
import java.util.Objects;

/**
 * Definition of a vector collection with vector dimensions and metric.
 */
public record VectorCollectionDef(
    String clusterName,
    String databaseName,
    String collectionName,
    int dimension,
    String distanceMetric, // "COSINE", "DOT", "EUCLIDEAN"
    Map<String, Object> indexConfig
) {
    public VectorCollectionDef {
        Objects.requireNonNull(clusterName, "clusterName must not be null");
        Objects.requireNonNull(databaseName, "databaseName must not be null");
        Objects.requireNonNull(collectionName, "collectionName must not be null");
        Objects.requireNonNull(distanceMetric, "distanceMetric must not be null");
        indexConfig = indexConfig != null ? Map.copyOf(indexConfig) : Map.of();
    }
}

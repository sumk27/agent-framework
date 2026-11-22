package com.agentplatform.rag.registry;

import java.util.Map;
import java.util.Objects;

/**
 * Definition of a managed Vector DB cluster (e.g. Qdrant, Milvus, PgVector).
 */
public record VectorClusterDef(
    String clusterName,
    String engineType, // "QDRANT", "PGVECTOR", "PINECONE"
    String endpoint,
    Map<String, Object> connectionConfig
) {
    public VectorClusterDef {
        Objects.requireNonNull(clusterName, "clusterName must not be null");
        Objects.requireNonNull(engineType, "engineType must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        connectionConfig = connectionConfig != null ? Map.copyOf(connectionConfig) : Map.of();
    }
}

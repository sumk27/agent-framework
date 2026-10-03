package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory thread-safe Vector Database implementation with strict RBAC pre-filtering.
 */
public class InMemoryVectorStore implements VectorStore {

    private final Map<String, RAGChunk> store = new ConcurrentHashMap<>();

    @Override
    public void upsert(List<RAGChunk> chunks) {
        for (RAGChunk chunk : chunks) {
            store.put(chunk.chunkId(), chunk);
        }
    }

    @Override
    public void delete(String tenantId, List<String> chunkIds) {
        for (String id : chunkIds) {
            RAGChunk c = store.get(id);
            if (c != null && c.tenantId().equalsIgnoreCase(tenantId)) {
                store.remove(id);
            }
        }
    }

    @Override
    public List<RAGSearchResult> search(
        List<Float> queryVector,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    ) {
        List<RAGSearchResult> results = new ArrayList<>();

        for (RAGChunk chunk : store.values()) {
            // STRICT PRE-FILTER: Unauthorized chunks are discarded before distance computation
            if (!RbacEvaluator.isAccessible(chunk, principal, tenantId)) {
                continue;
            }

            double similarity = cosineSimilarity(queryVector, chunk.vector());
            results.add(new RAGSearchResult(chunk, similarity, RAGSearchResult.MatchSource.DENSE_VECTOR));
        }

        results.sort(Comparator.comparingDouble(RAGSearchResult::score).reversed());
        return results.stream().limit(topK).toList();
    }

    @Override
    public int count(String tenantId) {
        return (int) store.values().stream()
            .filter(c -> c.tenantId().equalsIgnoreCase(tenantId))
            .count();
    }

    private double cosineSimilarity(List<Float> v1, List<Float> v2) {
        if (v1.isEmpty() || v2.isEmpty() || v1.size() != v2.size()) {
            return 0.0;
        }
        double dotProduct = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < v1.size(); i++) {
            dotProduct += v1.get(i) * v2.get(i);
            normA += Math.pow(v1.get(i), 2);
            normB += Math.pow(v2.get(i), 2);
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}

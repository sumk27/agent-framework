package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Hybrid RAG Search Engine that orchestrates parallel Lexical (BM25) and Dense Vector
 * retrieval, applying Reciprocal Rank Fusion (RRF) for superior precision and recall.
 */
public class HybridRAGSearchEngine {

    private final VectorStore vectorStore;
    private final LexicalStore lexicalStore;
    private final double vectorWeight;
    private final double lexicalWeight;

    public HybridRAGSearchEngine(VectorStore vectorStore, LexicalStore lexicalStore) {
        this(vectorStore, lexicalStore, 0.65, 0.35);
    }

    public HybridRAGSearchEngine(
        VectorStore vectorStore,
        LexicalStore lexicalStore,
        double vectorWeight,
        double lexicalWeight
    ) {
        this.vectorStore = vectorStore;
        this.lexicalStore = lexicalStore;
        this.vectorWeight = vectorWeight;
        this.lexicalWeight = lexicalWeight;
    }

    /**
     * Executes parallel hybrid retrieval and computes RRF fusion with strict RBAC.
     */
    public List<RAGSearchResult> hybridSearch(
        String queryText,
        List<Float> queryVector,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    ) {
        // Parallel retrieval via virtual threads
        var vectorFuture = CompletableFuture.supplyAsync(() ->
            vectorStore.search(queryVector, topK * 2, principal, tenantId)
        );

        var lexicalFuture = CompletableFuture.supplyAsync(() ->
            lexicalStore.search(queryText, topK * 2, principal, tenantId)
        );

        List<RAGSearchResult> vectorHits = vectorFuture.join();
        List<RAGSearchResult> lexicalHits = lexicalFuture.join();

        // Reciprocal Rank Fusion (k = 60 constant)
        final int k = 60;
        Map<String, Double> rrfScores = new HashMap<>();
        Map<String, RAGChunk> chunkCatalog = new HashMap<>();

        for (int rank = 0; rank < vectorHits.size(); rank++) {
            RAGChunk chunk = vectorHits.get(rank).chunk();
            chunkCatalog.put(chunk.chunkId(), chunk);
            double rrfDelta = vectorWeight / (k + rank + 1);
            rrfScores.merge(chunk.chunkId(), rrfDelta, Double::sum);
        }

        for (int rank = 0; rank < lexicalHits.size(); rank++) {
            RAGChunk chunk = lexicalHits.get(rank).chunk();
            chunkCatalog.put(chunk.chunkId(), chunk);
            double rrfDelta = lexicalWeight / (k + rank + 1);
            rrfScores.merge(chunk.chunkId(), rrfDelta, Double::sum);
        }

        List<RAGSearchResult> fusedResults = new ArrayList<>();
        for (Map.Entry<String, Double> entry : rrfScores.entrySet()) {
            RAGChunk chunk = chunkCatalog.get(entry.getKey());
            fusedResults.add(new RAGSearchResult(
                chunk,
                entry.getValue(),
                RAGSearchResult.MatchSource.HYBRID_RRF
            ));
        }

        fusedResults.sort(Comparator.comparingDouble(RAGSearchResult::score).reversed());
        return fusedResults.stream().limit(topK).toList();
    }
}

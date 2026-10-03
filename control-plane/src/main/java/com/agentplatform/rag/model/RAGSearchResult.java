package com.agentplatform.rag.model;

/**
 * Result returned from a RAG search query.
 */
public record RAGSearchResult(
    RAGChunk chunk,
    double score,
    MatchSource matchSource
) {
    public enum MatchSource {
        LEXICAL_BM25,
        DENSE_VECTOR,
        HYBRID_RRF
    }
}

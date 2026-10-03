package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import java.util.List;

/**
 * Interface for Elasticsearch / BM25 lexical full-text search with native RBAC pre-filtering.
 */
public interface LexicalStore {

    void upsert(List<RAGChunk> chunks);

    void delete(String tenantId, List<String> chunkIds);

    List<RAGSearchResult> search(
        String queryText,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    );

    int count(String tenantId);
}

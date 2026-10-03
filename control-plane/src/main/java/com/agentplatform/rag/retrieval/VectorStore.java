package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import java.util.List;

/**
 * Interface for Vector Database storage and similarity search with native RBAC pre-filtering.
 */
public interface VectorStore {

    void upsert(List<RAGChunk> chunks);

    void delete(String tenantId, List<String> chunkIds);

    List<RAGSearchResult> search(
        List<Float> queryVector,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    );

    int count(String tenantId);
}

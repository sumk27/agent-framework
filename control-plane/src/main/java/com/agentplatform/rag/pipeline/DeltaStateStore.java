package com.agentplatform.rag.pipeline;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Persists document and chunk fingerprints (SHA-256) to enable delta-only incremental RAG additions.
 */
public interface DeltaStateStore {

    Optional<String> getDocumentHash(String tenantId, String documentId);

    Set<String> getChunkIdsForDocument(String tenantId, String documentId);

    Optional<String> getChunkHash(String tenantId, String chunkId);

    void recordDocumentFingerprint(
        String tenantId,
        String documentId,
        String docHash,
        Map<String, String> chunkHashes
    );

    void removeDocument(String tenantId, String documentId);
}

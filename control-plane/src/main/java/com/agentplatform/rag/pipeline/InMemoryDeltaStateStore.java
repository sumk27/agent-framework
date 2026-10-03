package com.agentplatform.rag.pipeline;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory thread-safe Delta State Store for local execution and fast tests.
 */
public class InMemoryDeltaStateStore implements DeltaStateStore {

    // (tenantId + "#" + documentId) -> documentHash
    private final Map<String, String> docHashes = new ConcurrentHashMap<>();
    // (tenantId + "#" + documentId) -> Set<chunkId>
    private final Map<String, Set<String>> docChunks = new ConcurrentHashMap<>();
    // (tenantId + "#" + chunkId) -> chunkHash
    private final Map<String, String> chunkHashes = new ConcurrentHashMap<>();

    private String docKey(String tenantId, String documentId) {
        return tenantId + "#" + documentId;
    }

    private String chunkKey(String tenantId, String chunkId) {
        return tenantId + "#" + chunkId;
    }

    @Override
    public Optional<String> getDocumentHash(String tenantId, String documentId) {
        return Optional.ofNullable(docHashes.get(docKey(tenantId, documentId)));
    }

    @Override
    public Set<String> getChunkIdsForDocument(String tenantId, String documentId) {
        return docChunks.getOrDefault(docKey(tenantId, documentId), Set.of());
    }

    @Override
    public Optional<String> getChunkHash(String tenantId, String chunkId) {
        return Optional.ofNullable(chunkHashes.get(chunkKey(tenantId, chunkId)));
    }

    @Override
    public void recordDocumentFingerprint(
        String tenantId,
        String documentId,
        String docHash,
        Map<String, String> chunks
    ) {
        docHashes.put(docKey(tenantId, documentId), docHash);
        docChunks.put(docKey(tenantId, documentId), Set.copyOf(chunks.keySet()));
        for (Map.Entry<String, String> entry : chunks.entrySet()) {
            chunkHashes.put(chunkKey(tenantId, entry.getKey()), entry.getValue());
        }
    }

    @Override
    public void removeDocument(String tenantId, String documentId) {
        docHashes.remove(docKey(tenantId, documentId));
        Set<String> chunks = docChunks.remove(docKey(tenantId, documentId));
        if (chunks != null) {
            for (String chkId : chunks) {
                chunkHashes.remove(chunkKey(tenantId, chkId));
            }
        }
    }
}

package com.agentplatform.rag.model;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Immutable representation of a retrieved or indexed RAG Chunk.
 */
public record RAGChunk(
    String chunkId,
    String documentId,
    String documentHash,
    String chunkHash,
    String content,
    List<Float> vector,
    Map<String, String> metadata,
    ChunkAcl acl,
    String tenantId,
    @Nullable String parentChunkId
) {}

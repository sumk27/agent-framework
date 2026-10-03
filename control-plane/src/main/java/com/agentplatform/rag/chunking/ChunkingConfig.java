package com.agentplatform.rag.chunking;

/**
 * Configuration parameters for chunking strategies.
 */
public record ChunkingConfig(
    int chunkSize,
    int chunkOverlap,
    int parentChunkSize
) {
    public static ChunkingConfig standard() {
        return new ChunkingConfig(512, 64, 2048);
    }

    public static ChunkingConfig of(int chunkSize, int chunkOverlap) {
        return new ChunkingConfig(chunkSize, chunkOverlap, chunkSize * 4);
    }
}

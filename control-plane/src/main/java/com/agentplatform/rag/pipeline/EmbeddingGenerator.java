package com.agentplatform.rag.pipeline;

import java.util.List;

/**
 * Interface for generating dense vector embeddings from text.
 */
public interface EmbeddingGenerator {

    List<Float> generateEmbedding(String text);

    int vectorDimension();
}

package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.List;

/**
 * Strategy interface for document chunking.
 */
public interface Chunker {

    ChunkingStrategyType type();

    List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config);
}

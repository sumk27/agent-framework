package com.agentplatform.rag.pipeline;

import com.agentplatform.rag.chunking.Chunker;
import com.agentplatform.rag.chunking.ChunkerRegistry;
import com.agentplatform.rag.chunking.ChunkingConfig;
import com.agentplatform.rag.chunking.ChunkingStrategyType;
import com.agentplatform.rag.retrieval.LexicalStore;
import com.agentplatform.rag.retrieval.VectorStore;
import org.jspecify.annotations.Nullable;

/**
 * Fluent builder for creating Delta-enabled RAG Ingestion Pipelines.
 */
public class RAGPipelineBuilder {

    private final String pipelineId;
    private String tenantId = "default-tenant";
    private Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.FIXED_SIZE_SLIDING_WINDOW);
    private ChunkingConfig chunkingConfig = ChunkingConfig.standard();
    private @Nullable VectorStore vectorStore;
    private @Nullable LexicalStore lexicalStore;
    private @Nullable DeltaStateStore deltaStateStore;
    private EmbeddingGenerator embeddingGenerator = new DeterministicEmbeddingGenerator();

    private RAGPipelineBuilder(String pipelineId) {
        this.pipelineId = pipelineId;
    }

    public static RAGPipelineBuilder create(String pipelineId) {
        return new RAGPipelineBuilder(pipelineId);
    }

    public RAGPipelineBuilder tenantId(String tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    public RAGPipelineBuilder chunker(Chunker chunker) {
        this.chunker = chunker;
        return this;
    }

    public RAGPipelineBuilder withChunkingStrategy(ChunkingStrategyType type) {
        this.chunker = ChunkerRegistry.get(type);
        return this;
    }

    public RAGPipelineBuilder forUsecase(String usecase) {
        this.chunker = ChunkerRegistry.resolveForUsecase(usecase);
        return this;
    }

    public RAGPipelineBuilder chunkingConfig(ChunkingConfig config) {
        this.chunkingConfig = config;
        return this;
    }

    public RAGPipelineBuilder vectorStore(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
        return this;
    }

    public RAGPipelineBuilder lexicalStore(LexicalStore lexicalStore) {
        this.lexicalStore = lexicalStore;
        return this;
    }

    public RAGPipelineBuilder deltaStateStore(DeltaStateStore deltaStateStore) {
        this.deltaStateStore = deltaStateStore;
        return this;
    }

    public RAGPipelineBuilder embeddingGenerator(EmbeddingGenerator embeddingGenerator) {
        this.embeddingGenerator = embeddingGenerator;
        return this;
    }

    public RAGPipeline build() {
        if (vectorStore == null) {
            throw new IllegalStateException("VectorStore is required to build RAGPipeline");
        }
        if (lexicalStore == null) {
            throw new IllegalStateException("LexicalStore is required to build RAGPipeline");
        }
        DeltaStateStore actualDeltaStore = deltaStateStore != null ? deltaStateStore : new InMemoryDeltaStateStore();

        return new RAGPipeline(
            pipelineId,
            tenantId,
            chunker,
            chunkingConfig,
            vectorStore,
            lexicalStore,
            actualDeltaStore,
            embeddingGenerator
        );
    }
}

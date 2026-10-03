package com.agentplatform.rag.chunking;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Pre-set catalog of chunking strategies driven by application use-case.
 */
public final class ChunkerRegistry {

    private static final Map<ChunkingStrategyType, Chunker> STRATEGIES = new EnumMap<>(ChunkingStrategyType.class);

    static {
        register(new FixedSizeSlidingWindowChunker());
        register(new SemanticParagraphChunker());
        register(new MarkdownHeaderSectionChunker());
        register(new CodeAstAwareChunker());
        register(new HierarchicalParentChildChunker());
        register(new JsonKeyValueChunker());
    }

    private ChunkerRegistry() {}

    public static void register(Chunker chunker) {
        STRATEGIES.put(chunker.type(), chunker);
    }

    public static Chunker get(ChunkingStrategyType type) {
        Chunker chunker = STRATEGIES.get(type);
        if (chunker == null) {
            throw new IllegalArgumentException("Unsupported chunking strategy type: " + type);
        }
        return chunker;
    }

    /**
     * Resolves a chunking strategy from a user-specified use-case string.
     */
    public static Chunker resolveForUsecase(String usecase) {
        if (usecase == null || usecase.isBlank()) {
            return get(ChunkingStrategyType.FIXED_SIZE_SLIDING_WINDOW);
        }
        String normalized = usecase.trim().toLowerCase();

        if (normalized.contains("code") || normalized.contains("python") || normalized.contains("java") || normalized.contains("ast")) {
            return get(ChunkingStrategyType.CODE_AST_AWARE);
        } else if (normalized.contains("markdown") || normalized.contains("doc") || normalized.contains("wiki") || normalized.contains("header")) {
            return get(ChunkingStrategyType.MARKDOWN_HEADER_SECTION);
        } else if (normalized.contains("paragraph") || normalized.contains("article") || normalized.contains("book") || normalized.contains("prose")) {
            return get(ChunkingStrategyType.SEMANTIC_PARAGRAPH_BOUNDARY);
        } else if (normalized.contains("hierarch") || normalized.contains("parent") || normalized.contains("deep")) {
            return get(ChunkingStrategyType.HIERARCHICAL_PARENT_CHILD);
        } else if (normalized.contains("json") || normalized.contains("yaml") || normalized.contains("record") || normalized.contains("entity")) {
            return get(ChunkingStrategyType.JSON_KEY_VALUE_DOCUMENT);
        } else {
            return get(ChunkingStrategyType.FIXED_SIZE_SLIDING_WINDOW);
        }
    }
}

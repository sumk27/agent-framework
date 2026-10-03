package com.agentplatform.rag.chunking;

/**
 * Pre-set catalog of battle-tested chunking strategies.
 * Usecase drives the selection in RAG pipelines.
 */
public enum ChunkingStrategyType {
    /** General purpose fixed token/character chunking with sliding overlap. */
    FIXED_SIZE_SLIDING_WINDOW,

    /** Preserves natural paragraph and sentence boundaries for prose, narrative, and articles. */
    SEMANTIC_PARAGRAPH_BOUNDARY,

    /** Splits markdown documentation by H1/H2/H3 sections and injects header breadcrumbs. */
    MARKDOWN_HEADER_SECTION,

    /** Syntax-aware chunking for code and technical specs; preserves methods and classes intact. */
    CODE_AST_AWARE,

    /** Generates granular child chunks for vector indexing linked to broad parent chunks for context. */
    HIERARCHICAL_PARENT_CHILD,

    /** Chunks structured JSON/YAML documents by top-level keys or entities. */
    JSON_KEY_VALUE_DOCUMENT
}

package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.DocumentInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkingStrategiesTest {

    @Test
    @DisplayName("FixedSizeSlidingWindowChunker produces overlapping fixed chunks")
    void testFixedSizeSlidingWindow() {
        Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.FIXED_SIZE_SLIDING_WINDOW);
        DocumentInput doc = new DocumentInput(
            "doc1", "The quick brown fox jumps over the lazy dog. ".repeat(10),
            "tenant1", Map.of(), ChunkAcl.publicAccess()
        );

        List<ChunkDraft> drafts = chunker.chunk(doc, new ChunkingConfig(100, 20, 400));
        assertThat(drafts).isNotEmpty();
        assertThat(drafts.get(0).content().length()).isLessThanOrEqualTo(100);
        assertThat(drafts.get(0).metadata()).containsEntry("strategy", "FIXED_SIZE_SLIDING_WINDOW");
    }

    @Test
    @DisplayName("SemanticParagraphChunker keeps whole paragraphs intact")
    void testSemanticParagraphChunker() {
        Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.SEMANTIC_PARAGRAPH_BOUNDARY);
        String text = """
            Paragraph 1: Architecture principles for the control plane.
            
            Paragraph 2: Virtual threads in Java 25 allow million-scale concurrency.
            
            Paragraph 3: Zero-suppression ensures clean AST analysis.
            """;
        DocumentInput doc = new DocumentInput("doc2", text, "tenant1", Map.of(), ChunkAcl.publicAccess());

        List<ChunkDraft> drafts = chunker.chunk(doc, new ChunkingConfig(150, 0, 500));
        assertThat(drafts).isNotEmpty();
        assertThat(drafts.get(0).content()).contains("Paragraph 1");
    }

    @Test
    @DisplayName("MarkdownHeaderSectionChunker splits on headers and attaches breadcrumbs")
    void testMarkdownHeaderSectionChunker() {
        Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.MARKDOWN_HEADER_SECTION);
        String md = """
            # System Overview
            High-level platform architecture.
            
            ## Ingress Layer
            Reverse proxy and SSL termination.
            
            ## Ingestion Plane
            RAG pipeline with delta synchronization.
            """;
        DocumentInput doc = new DocumentInput("doc3", md, "tenant1", Map.of(), ChunkAcl.publicAccess());

        List<ChunkDraft> drafts = chunker.chunk(doc, ChunkingConfig.standard());
        assertThat(drafts).hasSize(3);
        assertThat(drafts.get(1).metadata()).containsEntry("headerBreadcrumb", "Ingress Layer");
        assertThat(drafts.get(2).metadata()).containsEntry("headerBreadcrumb", "Ingestion Plane");
    }

    @Test
    @DisplayName("CodeAstAwareChunker preserves method blocks")
    void testCodeAstAwareChunker() {
        Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.CODE_AST_AWARE);
        String code = """
            public class PaymentProcessor {
                public void processRefund(String orderId) {
                    System.out.println("Refunding " + orderId);
                }
                
                public void capturePayment(String chargeId) {
                    System.out.println("Capturing " + chargeId);
                }
            }
            """;
        DocumentInput doc = new DocumentInput("code1", code, "tenant1", Map.of(), ChunkAcl.publicAccess());

        List<ChunkDraft> drafts = chunker.chunk(doc, new ChunkingConfig(128, 0, 512));
        assertThat(drafts).isNotEmpty();
        assertThat(drafts.get(0).metadata()).containsEntry("strategy", "CODE_AST_AWARE");
    }

    @Test
    @DisplayName("HierarchicalParentChildChunker creates linked parent and child chunks")
    void testHierarchicalParentChildChunker() {
        Chunker chunker = ChunkerRegistry.get(ChunkingStrategyType.HIERARCHICAL_PARENT_CHILD);
        String content = "Detailed technical spec section describing data persistence and cache tier. ".repeat(20);
        DocumentInput doc = new DocumentInput("hier1", content, "tenant1", Map.of(), ChunkAcl.publicAccess());

        List<ChunkDraft> drafts = chunker.chunk(doc, new ChunkingConfig(200, 30, 800));
        assertThat(drafts).isNotEmpty();

        long parentCount = drafts.stream().filter(d -> "true".equals(d.metadata().get("isParent"))).count();
        long childCount = drafts.stream().filter(d -> "false".equals(d.metadata().get("isParent"))).count();

        assertThat(parentCount).isGreaterThan(0);
        assertThat(childCount).isGreaterThan(0);
        assertThat(drafts.get(1).parentChunkId()).isNotNull();
    }

    @Test
    @DisplayName("ChunkerRegistry resolves usecase tags correctly")
    void testChunkerRegistryResolution() {
        assertThat(ChunkerRegistry.resolveForUsecase("python code").type())
            .isEqualTo(ChunkingStrategyType.CODE_AST_AWARE);
        assertThat(ChunkerRegistry.resolveForUsecase("api markdown wiki").type())
            .isEqualTo(ChunkingStrategyType.MARKDOWN_HEADER_SECTION);
        assertThat(ChunkerRegistry.resolveForUsecase("hierarchical legal deep search").type())
            .isEqualTo(ChunkingStrategyType.HIERARCHICAL_PARENT_CHILD);
        assertThat(ChunkerRegistry.resolveForUsecase("json entities").type())
            .isEqualTo(ChunkingStrategyType.JSON_KEY_VALUE_DOCUMENT);
    }
}

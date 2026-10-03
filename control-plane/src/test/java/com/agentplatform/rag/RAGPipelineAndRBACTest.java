package com.agentplatform.rag;

import com.agentplatform.rag.chunking.ChunkingConfig;
import com.agentplatform.rag.chunking.ChunkingStrategyType;
import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.DocumentInput;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.rag.pipeline.*;
import com.agentplatform.rag.retrieval.*;
import com.agentplatform.security.rbac.RBACManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RAGPipelineAndRBACTest {

    private VectorStore vectorStore;
    private LexicalStore lexicalStore;
    private DeltaStateStore deltaStateStore;
    private HybridRAGSearchEngine hybridEngine;
    private EmbeddingGenerator embedder;

    @BeforeEach
    void setUp() {
        vectorStore = new InMemoryVectorStore();
        lexicalStore = new InMemoryLexicalStore();
        deltaStateStore = new InMemoryDeltaStateStore();
        hybridEngine = new HybridRAGSearchEngine(vectorStore, lexicalStore);
        embedder = new DeterministicEmbeddingGenerator();
    }

    @Test
    @DisplayName("Delta Pipeline: Sync 1 adds all chunks; Sync 2 skips unchanged docs; Sync 3 syncs only modified docs")
    void testDeltaOnlyIngestion() {
        RAGPipeline pipeline = RAGPipelineBuilder.create("test-delta-pipeline")
            .tenantId("tenant-acme")
            .withChunkingStrategy(ChunkingStrategyType.SEMANTIC_PARAGRAPH_BOUNDARY)
            .chunkingConfig(ChunkingConfig.standard())
            .vectorStore(vectorStore)
            .lexicalStore(lexicalStore)
            .deltaStateStore(deltaStateStore)
            .embeddingGenerator(embedder)
            .build();

        DocumentInput doc1 = new DocumentInput(
            "doc-faq",
            "Frequently asked question #1: How to reset password.\n\nFrequently asked question #2: How to update billing.",
            "tenant-acme",
            Map.of("source", "kb"),
            ChunkAcl.publicAccess()
        );

        DocumentInput doc2 = new DocumentInput(
            "doc-terms",
            "Terms of service: By using this service you agree to our terms.\n\nSection 2: Privacy and GDPR compliance.",
            "tenant-acme",
            Map.of("source", "legal"),
            ChunkAcl.publicAccess()
        );

        // --- Sync 1: Initial Ingestion ---
        DeltaIngestionReport report1 = pipeline.syncDelta(List.of(doc1, doc2));
        assertThat(report1.totalDocumentsEvaluated()).isEqualTo(2);
        assertThat(report1.unchangedDocumentsSkipped()).isEqualTo(0);
        assertThat(report1.processedDocuments()).isEqualTo(2);
        assertThat(report1.addedChunks()).isGreaterThan(0);
        assertThat(vectorStore.count("tenant-acme")).isEqualTo(report1.addedChunks());
        assertThat(lexicalStore.count("tenant-acme")).isEqualTo(report1.addedChunks());

        // --- Sync 2: Immediate Re-sync with identical documents ---
        // Delta store should recognize identical SHA-256 fingerprints and SKIP 100% of documents!
        DeltaIngestionReport report2 = pipeline.syncDelta(List.of(doc1, doc2));
        assertThat(report2.totalDocumentsEvaluated()).isEqualTo(2);
        assertThat(report2.unchangedDocumentsSkipped()).isEqualTo(2);
        assertThat(report2.processedDocuments()).isEqualTo(0);
        assertThat(report2.addedChunks()).isEqualTo(0);
        assertThat(report2.reusedChunks()).isEqualTo(0);

        // --- Sync 3: Modify ONLY doc1 (doc2 remains untouched) ---
        DocumentInput doc1Modified = new DocumentInput(
            "doc-faq",
            "Frequently asked question #1: How to reset password.\n\nFrequently asked question #3: New SSO login added.",
            "tenant-acme",
            Map.of("source", "kb"),
            ChunkAcl.publicAccess()
        );

        DeltaIngestionReport report3 = pipeline.syncDelta(List.of(doc1Modified, doc2));
        assertThat(report3.totalDocumentsEvaluated()).isEqualTo(2);
        assertThat(report3.unchangedDocumentsSkipped()).isEqualTo(1); // doc2 was skipped!
        assertThat(report3.processedDocuments()).isEqualTo(1);        // only doc1 was processed
    }

    @Test
    @DisplayName("RBAC Pre-filtering: Unauthorized users cannot retrieve confidential chunks even on exact match")
    void testRbacPreFiltering() {
        RAGPipeline pipeline = RAGPipelineBuilder.create("rbac-pipeline")
            .tenantId("tenant-acme")
            .withChunkingStrategy(ChunkingStrategyType.SEMANTIC_PARAGRAPH_BOUNDARY)
            .vectorStore(vectorStore)
            .lexicalStore(lexicalStore)
            .deltaStateStore(deltaStateStore)
            .embeddingGenerator(embedder)
            .build();

        // 1. Public document
        DocumentInput publicDoc = new DocumentInput(
            "doc-public",
            "Public product catalogue: Acme Platform version 2.0 with GenAI capabilities.",
            "tenant-acme",
            Map.of(),
            ChunkAcl.publicAccess()
        );

        // 2. Confidential executive salary document
        DocumentInput confidentialDoc = new DocumentInput(
            "doc-confidential",
            "Executive compensation: Executive quarterly bonus and salary ledger EBITDA.",
            "tenant-acme",
            Map.of(),
            ChunkAcl.confidentialAccess("executive-board", List.of("executive-board"), List.of("ROLE_CFO"))
        );

        pipeline.syncDelta(List.of(publicDoc, confidentialDoc));

        // Create Principals
        RBACManager.UserPrincipal regularUser = new RBACManager.UserPrincipal(
            "user_bob", "tenant-acme", List.of("engineering"), false
        );

        RBACManager.UserPrincipal cfoUser = new RBACManager.UserPrincipal(
            "user_alice", "tenant-acme", List.of("executive-board"), false
        );

        RBACManager.UserPrincipal sysAdmin = new RBACManager.UserPrincipal(
            "admin_root", "tenant-acme", List.of(), true
        );

        // --- Test 1: Regular user queries exact keyword "EBITDA" ---
        List<Float> queryVec = embedder.generateEmbedding("EBITDA executive compensation");
        List<RAGSearchResult> regularHits = hybridEngine.hybridSearch(
            "EBITDA executive compensation", queryVec, 5, regularUser, "tenant-acme"
        );
        // Regular user MUST NOT see the confidential document!
        assertThat(regularHits.stream().anyMatch(h -> h.chunk().documentId().equals("doc-confidential")))
            .as("Unauthorized user must never receive confidential chunks")
            .isFalse();

        // --- Test 2: CFO queries the same keyword ---
        List<RAGSearchResult> cfoHits = hybridEngine.hybridSearch(
            "EBITDA executive compensation", queryVec, 5, cfoUser, "tenant-acme"
        );
        assertThat(cfoHits.stream().anyMatch(h -> h.chunk().documentId().equals("doc-confidential")))
            .as("Authorized CFO must retrieve the confidential chunk")
            .isTrue();

        // --- Test 3: System Admin queries ---
        List<RAGSearchResult> adminHits = hybridEngine.hybridSearch(
            "EBITDA executive compensation", queryVec, 5, sysAdmin, "tenant-acme"
        );
        assertThat(adminHits.stream().anyMatch(h -> h.chunk().documentId().equals("doc-confidential")))
            .as("System admin must retrieve all chunks")
            .isTrue();
    }
}

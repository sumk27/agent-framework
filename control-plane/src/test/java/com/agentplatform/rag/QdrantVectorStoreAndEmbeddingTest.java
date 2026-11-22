package com.agentplatform.rag;

import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.rag.pipeline.LiveEmbeddingGenerator;
import com.agentplatform.rag.retrieval.QdrantVectorStore;
import com.agentplatform.security.rbac.RBACManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantVectorStoreAndEmbeddingTest {

    @Test
    @DisplayName("LiveEmbeddingGenerator: Generates normalized embeddings with dimension guarantee")
    void testLiveEmbeddingGenerator() {
        LiveEmbeddingGenerator generator = new LiveEmbeddingGenerator(
            "http://localhost:11434", "nomic-embed-text", null, 64
        );
        assertThat(generator.vectorDimension()).isEqualTo(64);

        List<Float> vector = generator.generateEmbedding("Customer service guidelines and refund policy");
        assertThat(vector).hasSize(64);

        // Vector should be unit-normalized
        double sumSquares = 0.0;
        for (float f : vector) {
            sumSquares += f * f;
        }
        assertThat(Math.sqrt(sumSquares)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    @DisplayName("QdrantVectorStore: Supports upsert, similarity search, and RBAC pre-filtering")
    void testQdrantVectorStoreFallbackAndRBAC() {
        QdrantVectorStore store = new QdrantVectorStore("http://localhost:6333", "test_collection", 64);

        LiveEmbeddingGenerator embeddingGen = new LiveEmbeddingGenerator(null, "test", null, 64);
        List<Float> publicVec = embeddingGen.generateEmbedding("General public refund FAQs");
        List<Float> confidentialVec = embeddingGen.generateEmbedding("Executive compensation and payroll report");

        RAGChunk publicChunk = new RAGChunk(
            "c_pub_1", "doc_1", "hash1", "chash1",
            "General refund is 30 days.",
            publicVec, Map.of("category", "faq"),
            ChunkAcl.publicAccess(), "tenant_alpha", null
        );

        RAGChunk confidentialChunk = new RAGChunk(
            "c_conf_1", "doc_2", "hash2", "chash2",
            "Executive bonus pool formula.",
            confidentialVec, Map.of("category", "hr"),
            new ChunkAcl("finance", List.of("finance"), List.of("admin"), List.of(), ChunkAcl.ClassificationLevel.CONFIDENTIAL),
            "tenant_alpha", null
        );

        store.upsert(List.of(publicChunk, confidentialChunk));
        assertThat(store.count("tenant_alpha")).isEqualTo(2);

        // Query by standard user (non-admin, not in finance group)
        RBACManager.UserPrincipal regularUser = new RBACManager.UserPrincipal(
            "user_bob", "org_1", List.of("support"), false
        );

        List<RAGSearchResult> resultsForBob = store.search(publicVec, 5, regularUser, "tenant_alpha");
        assertThat(resultsForBob).hasSize(1);
        assertThat(resultsForBob.get(0).chunk().chunkId()).isEqualTo("c_pub_1");

        // Query by Finance user
        RBACManager.UserPrincipal financeUser = new RBACManager.UserPrincipal(
            "user_alice", "org_1", List.of("finance"), false
        );
        List<RAGSearchResult> resultsForAlice = store.search(confidentialVec, 5, financeUser, "tenant_alpha");
        assertThat(resultsForAlice).isNotEmpty();
        assertThat(resultsForAlice.stream().anyMatch(r -> r.chunk().chunkId().equals("c_conf_1"))).isTrue();

        // Delete chunk
        store.delete("tenant_alpha", List.of("c_pub_1"));
        assertThat(store.count("tenant_alpha")).isEqualTo(1);
    }
}

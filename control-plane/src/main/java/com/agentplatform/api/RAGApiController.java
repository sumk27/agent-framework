package com.agentplatform.api;

import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.DocumentInput;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.rag.pipeline.DeltaIngestionReport;
import com.agentplatform.rag.pipeline.DeltaStateStore;
import com.agentplatform.rag.pipeline.DeterministicEmbeddingGenerator;
import com.agentplatform.rag.pipeline.RAGPipeline;
import com.agentplatform.rag.pipeline.RAGPipelineBuilder;
import com.agentplatform.rag.retrieval.HybridRAGSearchEngine;
import com.agentplatform.rag.retrieval.LexicalStore;
import com.agentplatform.rag.retrieval.VectorStore;
import com.agentplatform.security.rbac.RBACManager;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Controller dedicated to Hybrid RAG (Dense Vector + BM25 Lexical) Search and
 * incremental delta synchronization.
 */
@RestController
@RequestMapping("/v1")
public class RAGApiController {

    private final HybridRAGSearchEngine ragEngine;
    private final VectorStore vectorStore;
    private final LexicalStore lexicalStore;
    private final DeltaStateStore deltaStateStore;

    public RAGApiController(
            HybridRAGSearchEngine ragEngine,
            VectorStore vectorStore,
            LexicalStore lexicalStore,
            DeltaStateStore deltaStateStore) {
        this.ragEngine = ragEngine;
        this.vectorStore = vectorStore;
        this.lexicalStore = lexicalStore;
        this.deltaStateStore = deltaStateStore;
    }

    public record RAGSearchRequest(
            String query,
            @Nullable Integer topK,
            @Nullable String tenantId,
            @Nullable String userId,
            @Nullable String orgId,
            @Nullable List<String> groups,
            @Nullable List<String> roles,
            @Nullable Boolean isSystemAdmin) {
    }

    public record RAGSearchHit(
            String chunkId,
            String documentId,
            String content,
            double score,
            String matchSource,
            Map<String, String> metadata,
            String classificationLevel) {
    }

    public record RAGSearchResponse(
            String query,
            int totalHits,
            List<RAGSearchHit> results) {
    }

    public record DocumentSyncInput(
            String documentId,
            String content,
            @Nullable String ownerGroup,
            @Nullable List<String> allowedGroups,
            @Nullable List<String> allowedRoles,
            @Nullable List<String> allowedUsers,
            @Nullable String classification) {
    }

    public record RAGSyncRequest(
            String pipelineId,
            @Nullable String usecase,
            @Nullable String tenantId,
            List<DocumentSyncInput> documents) {
    }

    /**
     * RBAC-Filtered Hybrid RAG Search (Elasticsearch BM25 + Dense Vector DB with
     * RRF Fusion).
     */
    @PostMapping("/rag/search")
    public ResponseEntity<RAGSearchResponse> searchRAG(@RequestBody RAGSearchRequest request) {
        String tenant = request.tenantId() != null ? request.tenantId() : "default-tenant";
        int limit = request.topK() != null ? request.topK() : 5;

        RBACManager.UserPrincipal principal = new RBACManager.UserPrincipal(
                request.userId() != null ? request.userId() : "anonymous",
                request.orgId() != null ? request.orgId() : tenant,
                request.groups() != null ? request.groups() : List.of(),
                Boolean.TRUE.equals(request.isSystemAdmin()));

        DeterministicEmbeddingGenerator embedder = new DeterministicEmbeddingGenerator();
        List<Float> queryVector = embedder.generateEmbedding(request.query());

        List<RAGSearchResult> hits = ragEngine.hybridSearch(
                request.query(), queryVector, limit, principal, tenant);

        List<RAGSearchHit> formattedHits = hits.stream().map(h -> new RAGSearchHit(
                h.chunk().chunkId(),
                h.chunk().documentId(),
                h.chunk().content(),
                h.score(),
                h.matchSource().name(),
                h.chunk().metadata(),
                h.chunk().acl().classificationLevel().name())).toList();

        return ResponseEntity.ok(new RAGSearchResponse(request.query(), formattedHits.size(), formattedHits));
    }

    /**
     * Trigger Incremental Delta-Addition Ingestion on a RAG Pipeline.
     */
    @PostMapping("/rag/sync")
    public ResponseEntity<DeltaIngestionReport> syncPipeline(@RequestBody RAGSyncRequest request) {
        String pipelineId = request.pipelineId() != null ? request.pipelineId() : "default-pipeline";
        String tenant = request.tenantId() != null ? request.tenantId() : "default-tenant";
        String usecase = request.usecase() != null ? request.usecase() : "general";

        RAGPipeline pipeline = RAGPipelineBuilder.create(pipelineId)
                .tenantId(tenant)
                .forUsecase(usecase)
                .vectorStore(vectorStore)
                .lexicalStore(lexicalStore)
                .deltaStateStore(deltaStateStore)
                .build();

        List<DocumentInput> docInputs = request.documents().stream().map(d -> {
            ChunkAcl.ClassificationLevel level = ChunkAcl.ClassificationLevel.PUBLIC;
            if (d.classification() != null) {
                try {
                    level = ChunkAcl.ClassificationLevel.valueOf(d.classification().toUpperCase());
                } catch (IllegalArgumentException ignored) {
                }
            }
            ChunkAcl acl = new ChunkAcl(
                    d.ownerGroup(),
                    d.allowedGroups() != null ? d.allowedGroups() : List.of(),
                    d.allowedRoles() != null ? d.allowedRoles() : List.of(),
                    d.allowedUsers() != null ? d.allowedUsers() : List.of(),
                    level);
            String docId = d.documentId() != null ? d.documentId() : UUID.randomUUID().toString();
            String safePipeId = pipelineId != null ? pipelineId : "default";
            return new DocumentInput(docId, d.content(), tenant, Map.of("pipeline", safePipeId), acl);
        }).toList();

        DeltaIngestionReport report = pipeline.syncDelta(docInputs);
        return ResponseEntity.ok(report);
    }
}

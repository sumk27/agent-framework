package com.agentplatform.rag.pipeline;

import com.agentplatform.rag.chunking.ChunkDraft;
import com.agentplatform.rag.chunking.Chunker;
import com.agentplatform.rag.chunking.ChunkingConfig;
import com.agentplatform.rag.model.DocumentInput;
import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.retrieval.LexicalStore;
import com.agentplatform.rag.retrieval.VectorStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Executes delta-only RAG ingestion.
 * Evaluates document and chunk fingerprints to completely eliminate redundant embedding and indexing operations.
 */
public class RAGPipeline {

    private final String pipelineId;
    private final String tenantId;
    private final Chunker chunker;
    private final ChunkingConfig chunkingConfig;
    private final VectorStore vectorStore;
    private final LexicalStore lexicalStore;
    private final DeltaStateStore deltaStateStore;
    private final EmbeddingGenerator embeddingGenerator;

    public RAGPipeline(
        String pipelineId,
        String tenantId,
        Chunker chunker,
        ChunkingConfig chunkingConfig,
        VectorStore vectorStore,
        LexicalStore lexicalStore,
        DeltaStateStore deltaStateStore,
        EmbeddingGenerator embeddingGenerator
    ) {
        this.pipelineId = pipelineId;
        this.tenantId = tenantId;
        this.chunker = chunker;
        this.chunkingConfig = chunkingConfig;
        this.vectorStore = vectorStore;
        this.lexicalStore = lexicalStore;
        this.deltaStateStore = deltaStateStore;
        this.embeddingGenerator = embeddingGenerator;
    }

    public String pipelineId() {
        return pipelineId;
    }

    public String tenantId() {
        return tenantId;
    }

    /**
     * Ingests a collection of documents using delta additions only.
     */
    public DeltaIngestionReport syncDelta(List<DocumentInput> documents) {
        long startTime = System.currentTimeMillis();
        int totalDocs = documents.size();
        int unchangedSkipped = 0;
        int processedDocs = 0;
        int addedChunks = 0;
        int reusedChunks = 0;
        int purgedChunks = 0;

        for (DocumentInput doc : documents) {
            String docHash = computeSha256(doc.content() + "#" + doc.acl().classificationLevel());
            Optional<String> existingDocHash = deltaStateStore.getDocumentHash(tenantId, doc.documentId());

            // 1. Document-Level Delta Check: If unchanged, skip entirely!
            if (existingDocHash.isPresent() && existingDocHash.get().equals(docHash)) {
                unchangedSkipped++;
                continue;
            }

            processedDocs++;
            List<ChunkDraft> drafts = chunker.chunk(doc, chunkingConfig);
            List<RAGChunk> chunksToUpsert = new ArrayList<>();
            Map<String, String> newChunkHashes = new HashMap<>();

            Set<String> previousChunkIds = deltaStateStore.getChunkIdsForDocument(tenantId, doc.documentId());
            Set<String> currentChunkIds = new HashSet<>();

            for (ChunkDraft draft : drafts) {
                String chunkHash = computeSha256(draft.content());
                String chunkId = doc.documentId() + "_chk_" + draft.index();
                currentChunkIds.add(chunkId);
                newChunkHashes.put(chunkId, chunkHash);

                Optional<String> existingChunkHash = deltaStateStore.getChunkHash(tenantId, chunkId);
                if (existingChunkHash.isPresent() && existingChunkHash.get().equals(chunkHash)) {
                    // Chunk text identical: reuse without re-embedding!
                    reusedChunks++;
                } else {
                    // New or modified chunk: generate vector embedding
                    List<Float> vector = embeddingGenerator.generateEmbedding(draft.content());
                    RAGChunk newChunk = new RAGChunk(
                        chunkId,
                        doc.documentId(),
                        docHash,
                        chunkHash,
                        draft.content(),
                        vector,
                        draft.metadata(),
                        doc.acl(),
                        tenantId,
                        draft.parentChunkId()
                    );
                    chunksToUpsert.add(newChunk);
                    addedChunks++;
                }
            }

            // 2. Tombstone Purging: Remove chunks previously existing that are no longer in doc
            List<String> toPurge = new ArrayList<>();
            for (String oldChunkId : previousChunkIds) {
                if (!currentChunkIds.contains(oldChunkId)) {
                    toPurge.add(oldChunkId);
                }
            }
            if (!toPurge.isEmpty()) {
                vectorStore.delete(tenantId, toPurge);
                lexicalStore.delete(tenantId, toPurge);
                purgedChunks += toPurge.size();
            }

            // 3. Upsert new/modified chunks into both Vector DB and Elasticsearch
            if (!chunksToUpsert.isEmpty()) {
                vectorStore.upsert(chunksToUpsert);
                lexicalStore.upsert(chunksToUpsert);
            }

            // 4. Update Delta State Store
            deltaStateStore.recordDocumentFingerprint(tenantId, doc.documentId(), docHash, newChunkHashes);
        }

        long durationMs = System.currentTimeMillis() - startTime;
        return new DeltaIngestionReport(
            pipelineId,
            totalDocs,
            unchangedSkipped,
            processedDocs,
            addedChunks,
            reusedChunks,
            purgedChunks,
            durationMs
        );
    }

    private String computeSha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : digest) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 digest unavailable", e);
        }
    }
}

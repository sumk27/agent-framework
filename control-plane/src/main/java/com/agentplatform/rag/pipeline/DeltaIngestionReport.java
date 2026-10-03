package com.agentplatform.rag.pipeline;

/**
 * Audit metrics returned after a delta-only RAG ingestion run.
 */
public record DeltaIngestionReport(
    String pipelineId,
    int totalDocumentsEvaluated,
    int unchangedDocumentsSkipped,
    int processedDocuments,
    int addedChunks,
    int reusedChunks,
    int purgedChunks,
    long durationMs
) {}

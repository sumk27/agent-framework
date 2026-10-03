package com.agentplatform.rag.model;

import java.util.Map;

/**
 * Raw document provided for chunking and ingestion.
 */
public record DocumentInput(
    String documentId,
    String content,
    String tenantId,
    Map<String, String> metadata,
    ChunkAcl acl
) {}

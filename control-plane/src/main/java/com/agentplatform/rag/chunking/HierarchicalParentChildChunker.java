package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Creates granular child chunks linked to large parent context chunks.
 * Optimizes the balance between vector search precision (child) and synthesis context (parent).
 */
public class HierarchicalParentChildChunker implements Chunker {

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.HIERARCHICAL_PARENT_CHILD;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String text = document.content();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (text.isBlank()) {
            return drafts;
        }

        int parentSize = Math.max(512, config.parentChunkSize());
        int childSize = Math.max(128, config.chunkSize());
        int childOverlap = config.chunkOverlap();
        int childStep = Math.max(64, childSize - childOverlap);

        int draftIndex = 0;
        int parentIndex = 0;

        for (int pStart = 0; pStart < text.length(); pStart += parentSize) {
            int pEnd = Math.min(pStart + parentSize, text.length());
            String parentContent = text.substring(pStart, pEnd).trim();
            String parentChunkId = "parent_" + (parentIndex++);

            // Add the parent chunk itself
            drafts.add(new ChunkDraft(
                draftIndex++,
                parentContent,
                Map.of("strategy", type().name(), "isParent", "true", "chunkRole", "PARENT_CONTEXT"),
                parentChunkId
            ));

            // Generate child chunks for this parent
            for (int cStart = 0; cStart < parentContent.length(); cStart += childStep) {
                int cEnd = Math.min(cStart + childSize, parentContent.length());
                String childContent = parentContent.substring(cStart, cEnd).trim();
                if (!childContent.isEmpty()) {
                    drafts.add(new ChunkDraft(
                        draftIndex++,
                        childContent,
                        Map.of(
                            "strategy", type().name(),
                            "isParent", "false",
                            "chunkRole", "CHILD_SEARCH_TARGET",
                            "parentRef", parentChunkId
                        ),
                        parentChunkId
                    ));
                }
                if (cEnd == parentContent.length()) break;
            }
            if (pEnd == text.length()) break;
        }

        return drafts;
    }
}

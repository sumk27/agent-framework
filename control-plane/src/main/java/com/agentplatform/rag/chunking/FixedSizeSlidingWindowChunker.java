package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * General-purpose fixed-size chunking with sliding overlap window.
 */
public class FixedSizeSlidingWindowChunker implements Chunker {

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.FIXED_SIZE_SLIDING_WINDOW;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String text = document.content();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (text.isBlank()) {
            return drafts;
        }

        int size = Math.max(64, config.chunkSize());
        int overlap = Math.min(config.chunkOverlap(), size / 2);
        int step = size - overlap;

        int index = 0;
        for (int start = 0; start < text.length(); start += step) {
            int end = Math.min(start + size, text.length());
            String chunkContent = text.substring(start, end).trim();
            if (!chunkContent.isEmpty()) {
                drafts.add(new ChunkDraft(
                    index++,
                    chunkContent,
                    Map.of(
                        "startOffset", String.valueOf(start),
                        "endOffset", String.valueOf(end),
                        "strategy", type().name()
                    ),
                    null
                ));
            }
            if (end == text.length()) {
                break;
            }
        }
        return drafts;
    }
}

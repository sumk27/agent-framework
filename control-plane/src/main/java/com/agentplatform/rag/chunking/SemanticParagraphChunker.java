package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Chunker that respects paragraph and sentence boundaries for natural narrative flow.
 */
public class SemanticParagraphChunker implements Chunker {

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.SEMANTIC_PARAGRAPH_BOUNDARY;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String text = document.content();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (text.isBlank()) {
            return drafts;
        }

        String[] rawParagraphs = text.split("\\n\\s*\\n");
        int targetSize = Math.max(128, config.chunkSize());

        StringBuilder currentBuffer = new StringBuilder();
        int index = 0;

        for (String paragraph : rawParagraphs) {
            String clean = paragraph.trim();
            if (clean.isEmpty()) continue;

            if (currentBuffer.length() + clean.length() > targetSize && !currentBuffer.isEmpty()) {
                drafts.add(new ChunkDraft(
                    index++,
                    currentBuffer.toString().trim(),
                    Map.of("strategy", type().name(), "paragraphCount", "accumulated"),
                    null
                ));
                currentBuffer.setLength(0);
            }

            if (!currentBuffer.isEmpty()) {
                currentBuffer.append("\n\n");
            }
            currentBuffer.append(clean);
        }

        if (!currentBuffer.isEmpty()) {
            drafts.add(new ChunkDraft(
                index,
                currentBuffer.toString().trim(),
                Map.of("strategy", type().name()),
                null
            ));
        }

        return drafts;
    }
}

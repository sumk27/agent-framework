package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Splits Markdown documentation along H1/H2/H3 header boundaries and injects breadcrumbs.
 */
public class MarkdownHeaderSectionChunker implements Chunker {

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.MARKDOWN_HEADER_SECTION;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String text = document.content();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (text.isBlank()) {
            return drafts;
        }

        String[] lines = text.split("\\R");
        StringBuilder currentContent = new StringBuilder();
        String currentHeader = "Introduction";
        int index = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                if (!currentContent.isEmpty()) {
                    drafts.add(new ChunkDraft(
                        index++,
                        currentContent.toString().trim(),
                        Map.of(
                            "strategy", type().name(),
                            "headerBreadcrumb", currentHeader
                        ),
                        null
                    ));
                    currentContent.setLength(0);
                }
                currentHeader = trimmed.replaceAll("^#+\\s*", "");
                currentContent.append("## ").append(currentHeader).append("\n\n");
            } else {
                currentContent.append(line).append("\n");
            }
        }

        if (!currentContent.isEmpty()) {
            drafts.add(new ChunkDraft(
                index,
                currentContent.toString().trim(),
                Map.of(
                    "strategy", type().name(),
                    "headerBreadcrumb", currentHeader
                ),
                null
            ));
        }

        return drafts;
    }
}

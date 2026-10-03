package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Chunker that preserves JSON key-value records and entity boundaries intact.
 */
public class JsonKeyValueChunker implements Chunker {

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.JSON_KEY_VALUE_DOCUMENT;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String text = document.content().trim();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (text.isBlank()) {
            return drafts;
        }

        // Support both JSON Lines (NDJSON) and comma-separated top-level elements
        String[] records = text.startsWith("[") && text.endsWith("]")
            ? text.substring(1, text.length() - 1).split("\\},\\s*\\{")
            : text.split("\\R");

        int index = 0;
        for (String record : records) {
            String clean = record.trim();
            if (clean.isEmpty()) continue;
            if (!clean.startsWith("{") && !clean.endsWith("}") && !clean.startsWith("[")) {
                clean = "{\n  " + clean + "\n}";
            }

            drafts.add(new ChunkDraft(
                index++,
                clean,
                Map.of("strategy", type().name(), "format", "json_entity"),
                null
            ));
        }

        return drafts;
    }
}

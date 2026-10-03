package com.agentplatform.rag.chunking;

import com.agentplatform.rag.model.DocumentInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Syntax and structure-aware chunker for source code and technical specifications.
 * Preserves classes, interfaces, and methods as contiguous units.
 */
public class CodeAstAwareChunker implements Chunker {

    private static final Pattern CODE_BOUNDARY = Pattern.compile(
        "^\\s*(public|private|protected|static|final|class|interface|record|enum|def|fn|async\\s+def|function)\\s+.*",
        Pattern.MULTILINE
    );

    @Override
    public ChunkingStrategyType type() {
        return ChunkingStrategyType.CODE_AST_AWARE;
    }

    @Override
    public List<ChunkDraft> chunk(DocumentInput document, ChunkingConfig config) {
        String code = document.content();
        List<ChunkDraft> drafts = new ArrayList<>();
        if (code.isBlank()) {
            return drafts;
        }

        String[] lines = code.split("\\R");
        StringBuilder currentUnit = new StringBuilder();
        int index = 0;
        int targetSize = Math.max(256, config.chunkSize());

        for (String line : lines) {
            boolean isNewDecl = CODE_BOUNDARY.matcher(line).matches();

            if (isNewDecl && currentUnit.length() > targetSize) {
                drafts.add(new ChunkDraft(
                    index++,
                    currentUnit.toString().trim(),
                    Map.of("strategy", type().name(), "unitType", "code_symbol"),
                    null
                ));
                currentUnit.setLength(0);
            }

            currentUnit.append(line).append("\n");
        }

        if (!currentUnit.isEmpty()) {
            drafts.add(new ChunkDraft(
                index,
                currentUnit.toString().trim(),
                Map.of("strategy", type().name(), "unitType", "code_symbol"),
                null
            ));
        }

        return drafts;
    }
}

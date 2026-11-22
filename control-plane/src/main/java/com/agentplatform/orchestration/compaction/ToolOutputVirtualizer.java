package com.agentplatform.orchestration.compaction;

import com.agentplatform.ephemeral.EphemeralStateStore;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * Enterprise Tool Output Virtualizer & Head/Tail Truncator.
 * Prevents large tool outputs (e.g. multi-megabyte API responses, thousands of log lines)
 * from exhausting LLM context limits or causing attention dilution.
 * Spills oversized payloads to EphemeralStateStore with line-offset paging support.
 */
public class ToolOutputVirtualizer {

    public static final int DEFAULT_MAX_CHARS = 4096;
    public static final int DEFAULT_HEAD_LINES = 25;
    public static final int DEFAULT_TAIL_LINES = 15;
    public static final Duration DEFAULT_SCRATCH_TTL = Duration.ofHours(2);

    private final @Nullable EphemeralStateStore stateStore;
    private final int maxInlineChars;
    private final int headLines;
    private final int tailLines;

    public record VirtualizedOutput(
        String displayedOutput,
        boolean wasTruncated,
        int totalLines,
        int totalBytes,
        @Nullable String scratchRef
    ) {}

    public ToolOutputVirtualizer() {
        this(null, DEFAULT_MAX_CHARS, DEFAULT_HEAD_LINES, DEFAULT_TAIL_LINES);
    }

    public ToolOutputVirtualizer(@Nullable EphemeralStateStore stateStore) {
        this(stateStore, DEFAULT_MAX_CHARS, DEFAULT_HEAD_LINES, DEFAULT_TAIL_LINES);
    }

    public ToolOutputVirtualizer(
        @Nullable EphemeralStateStore stateStore,
        int maxInlineChars,
        int headLines,
        int tailLines
    ) {
        this.stateStore = stateStore;
        this.maxInlineChars = maxInlineChars > 0 ? maxInlineChars : DEFAULT_MAX_CHARS;
        this.headLines = headLines > 0 ? headLines : DEFAULT_HEAD_LINES;
        this.tailLines = tailLines > 0 ? tailLines : DEFAULT_TAIL_LINES;
    }

    /**
     * Virtualizes a tool output payload. If the output exceeds maxInlineChars,
     * it truncates to head and tail line windows and spills the full payload to scratch storage.
     */
    public VirtualizedOutput virtualize(String toolName, @Nullable String runId, String rawOutput) {
        if (rawOutput == null || rawOutput.length() <= maxInlineChars) {
            int lines = rawOutput == null ? 0 : rawOutput.split("\r?\n", -1).length;
            int bytes = rawOutput == null ? 0 : rawOutput.getBytes(StandardCharsets.UTF_8).length;
            return new VirtualizedOutput(rawOutput != null ? rawOutput : "", false, lines, bytes, null);
        }

        String[] allLines = rawOutput.split("\r?\n", -1);
        int totalLines = allLines.length;
        int totalBytes = rawOutput.getBytes(StandardCharsets.UTF_8).length;

        String safeRunId = (runId != null && !runId.isBlank()) ? runId : "global";
        String token = UUID.randomUUID().toString().substring(0, 8);
        String scratchRef = "scratch://runs/" + safeRunId + "/tools/" + toolName + "/" + token;

        if (stateStore != null) {
            stateStore.set(scratchRef, rawOutput, DEFAULT_SCRATCH_TTL);
        }

        StringBuilder sb = new StringBuilder();
        int headCount = Math.min(headLines, totalLines);
        for (int i = 0; i < headCount; i++) {
            sb.append(allLines[i]).append("\n");
        }

        int omittedLines = Math.max(0, totalLines - headLines - tailLines);
        int omittedBytes = Math.max(0, totalBytes - sb.length());

        sb.append("\n... [TOOL OUTPUT TRUNCATED: ")
          .append(omittedLines).append(" lines (~").append(omittedBytes / 1024).append(" KB) omitted to preserve context headroom] ...\n");
        sb.append("[Full output saved to scratch storage: '").append(scratchRef).append("']\n");
        sb.append("[To inspect a specific line slice, invoke tool: read_scratch(scratch_ref='")
          .append(scratchRef).append("', offset=0, limit=50)]\n\n");

        if (totalLines > headLines) {
            int tailStart = Math.max(headLines, totalLines - tailLines);
            for (int i = tailStart; i < totalLines; i++) {
                sb.append(allLines[i]);
                if (i < totalLines - 1) {
                    sb.append("\n");
                }
            }
        }

        return new VirtualizedOutput(sb.toString(), true, totalLines, totalBytes, scratchRef);
    }

    /**
     * Reads a slice from spilled scratch output with line offset and limit.
     */
    public Optional<String> readScratchSlice(String scratchRef, int offsetLine, int limitLines) {
        if (stateStore == null) {
            return Optional.empty();
        }
        Optional<String> fullContentOpt = stateStore.get(scratchRef);
        if (fullContentOpt.isEmpty()) {
            return Optional.empty();
        }

        String[] lines = fullContentOpt.get().split("\r?\n", -1);
        if (offsetLine < 0 || offsetLine >= lines.length) {
            return Optional.of("");
        }

        int maxLimit = limitLines > 0 ? limitLines : 50;
        int end = Math.min(lines.length, offsetLine + maxLimit);
        StringJoiner sj = new StringJoiner("\n");
        for (int i = offsetLine; i < end; i++) {
            sj.add(lines[i]);
        }
        return Optional.of(sj.toString());
    }

    public int maxInlineChars() {
        return maxInlineChars;
    }

    public int headLines() {
        return headLines;
    }

    public int tailLines() {
        return tailLines;
    }
}

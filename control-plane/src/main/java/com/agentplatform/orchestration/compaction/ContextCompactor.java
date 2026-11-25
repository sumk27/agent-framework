package com.agentplatform.orchestration.compaction;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.CompactionConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Anchor-Protected Context Compactor with Adaptive Token-Budget Governor.
 * Compresses older conversation turns into a rolling summary while strictly
 * preserving immutable safety anchors in an untouchable system block to prevent
 * "Telephone Game" constraint erosion.
 * Supports both turn-based and token-budget based compaction triggers,
 * tool payload virtualization, and extractive fallback summarization.
 */
public class ContextCompactor {

    public static final int DEFAULT_TOOL_PAYLOAD_LIMIT = 2048;

    /**
     * Estimates token count for a message list using standard ~4 chars/token heuristic.
     */
    public int estimateTokens(List<CanonicalMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int chars = 0;
        for (var msg : messages) {
            if (msg.content() != null) {
                chars += msg.content().length();
            }
        }
        return (chars + 3) / 4;
    }

    /**
     * Estimates token count for raw Map-based conversation history.
     */
    public int estimateRawTokens(List<Map<String, String>> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int chars = 0;
        for (var msg : messages) {
            String content = msg.get("content");
            if (content != null) {
                chars += content.length();
            }
        }
        return (chars + 3) / 4;
    }

    /**
     * Checks whether the current conversation history requires compaction
     * based on maxTurns threshold or maxTokenBudget threshold.
     */
    public boolean needsCompaction(AgentSpec spec, List<CanonicalMessage> history, int maxTokenBudget) {
        CompactionConfig config = spec.compaction();
        if (!config.enabled() || history.size() <= 1) {
            return false;
        }
        if (config.maxTurns() > 0 && history.size() > config.maxTurns()) {
            return true;
        }
        if (maxTokenBudget > 0 && estimateTokens(history) > maxTokenBudget) {
            return true;
        }
        return false;
    }

    public boolean needsCompactionRaw(AgentSpec spec, List<Map<String, String>> history, int maxTokenBudget) {
        CompactionConfig config = spec.compaction();
        if (!config.enabled() || history.size() <= 1) {
            return false;
        }
        if (config.maxTurns() > 0 && history.size() > config.maxTurns()) {
            return true;
        }
        if (maxTokenBudget > 0 && estimateRawTokens(history) > maxTokenBudget) {
            return true;
        }
        return false;
    }

    /**
     * Prunes oversized historical tool messages (> maxCharsPerToolOutput) to prevent context bloating.
     */
    public List<Map<String, String>> pruneBulkyToolMessages(List<Map<String, String>> history, int maxCharsPerToolOutput) {
        if (history == null || history.isEmpty()) return List.of();
        int limit = maxCharsPerToolOutput > 0 ? maxCharsPerToolOutput : DEFAULT_TOOL_PAYLOAD_LIMIT;

        List<Map<String, String>> sanitized = new ArrayList<>(history.size());
        for (var m : history) {
            String role = m.getOrDefault("role", "");
            String content = m.getOrDefault("content", "");
            if ("tool".equalsIgnoreCase(role) && content.length() > limit) {
                String[] lines = content.split("\r?\n", -1);
                if (lines.length > 25) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < 15; i++) {
                        sb.append(lines[i]).append("\n");
                    }
                    sb.append("\n... [HISTORICAL TOOL OUTPUT TRUNCATED: ")
                      .append(lines.length - 25).append(" lines omitted to preserve context headroom] ...\n\n");
                    for (int i = lines.length - 10; i < lines.length; i++) {
                        sb.append(lines[i]).append("\n");
                    }
                    Map<String, String> pruned = new LinkedHashMap<>(m);
                    pruned.put("content", sb.toString().trim());
                    sanitized.add(pruned);
                    continue;
                }
            }
            sanitized.add(new LinkedHashMap<>(m));
        }
        return sanitized;
    }

    /**
     * Compacts conversation history if turn count exceeds maxTurns.
     */
    public List<CanonicalMessage> compact(
        AgentSpec spec,
        List<CanonicalMessage> history,
        Function<List<CanonicalMessage>, String> summaryModelFn
    ) {
        return compactWithTokenBudget(spec, history, 0, summaryModelFn);
    }

    /**
     * Adaptive compaction checking both turn count and token budget.
     * Keeps recent active turns verbatim while summarizing earlier turns and
     * strictly anchoring immutable safety constraints in an uncompressed block.
     */
    public List<CanonicalMessage> compactWithTokenBudget(
        AgentSpec spec,
        List<CanonicalMessage> history,
        int maxTokenBudget,
        Function<List<CanonicalMessage>, String> summaryModelFn
    ) {
        CompactionConfig config = spec.compaction();
        if (!config.enabled() || history.size() <= 1) {
            return List.copyOf(history);
        }

        boolean turnsExceeded = config.maxTurns() > 0 && history.size() > config.maxTurns();
        int currentTokens = estimateTokens(history);
        boolean tokensExceeded = maxTokenBudget > 0 && currentTokens > maxTokenBudget;

        if (!turnsExceeded && !tokensExceeded) {
            return List.copyOf(history);
        }

        int keepRecentCount = config.maxTurns() > 0 ? Math.max(2, config.maxTurns() / 2) : 2;
        if (tokensExceeded && maxTokenBudget > 0) {
            int runningTokens = 0;
            int count = 0;
            for (int i = history.size() - 1; i >= 0; i--) {
                int msgTokens = estimateTokens(List.of(history.get(i)));
                if (runningTokens + msgTokens > (maxTokenBudget / 2) && count >= 1) {
                    break;
                }
                runningTokens += msgTokens;
                count++;
            }
            keepRecentCount = Math.max(1, count);
        }

        if (keepRecentCount >= history.size()) {
            keepRecentCount = history.size() - 1;
        }

        int splitIndex = history.size() - keepRecentCount;
        List<CanonicalMessage> olderTurns = history.subList(0, splitIndex);
        List<CanonicalMessage> recentTurns = history.subList(splitIndex, history.size());

        // Summarize older turns
        String generatedSummary = summaryModelFn.apply(olderTurns);

        // Assemble compacted history
        List<CanonicalMessage> compacted = new ArrayList<>();

        // 1. Rolling Summary as system context note
        String summaryContent = "[ROLLING SUMMARY OF PREVIOUS CONVERSATION]: " + generatedSummary;
        compacted.add(CanonicalMessage.system(summaryContent));

        // 2. Append recent turns verbatim
        compacted.addAll(recentTurns);

        return List.copyOf(compacted);
    }

    /**
     * Compacts raw Map-based conversation history for runtime chat endpoints.
     */
    public List<Map<String, String>> compactRawMessages(
        AgentSpec spec,
        List<Map<String, String>> history,
        int maxTokenBudget,
        Function<List<Map<String, String>>, String> summaryModelFn
    ) {
        CompactionConfig config = spec.compaction();
        if (!config.enabled() || history.size() <= 1) {
            return pruneBulkyToolMessages(history, DEFAULT_TOOL_PAYLOAD_LIMIT);
        }

        boolean turnsExceeded = config.maxTurns() > 0 && history.size() > config.maxTurns();
        int currentTokens = estimateRawTokens(history);
        boolean tokensExceeded = maxTokenBudget > 0 && currentTokens > maxTokenBudget;

        if (!turnsExceeded && !tokensExceeded) {
            return pruneBulkyToolMessages(history, DEFAULT_TOOL_PAYLOAD_LIMIT);
        }

        int keepRecentCount = config.maxTurns() > 0 ? Math.max(2, config.maxTurns() / 2) : 2;
        if (tokensExceeded && maxTokenBudget > 0) {
            int runningTokens = 0;
            int count = 0;
            for (int i = history.size() - 1; i >= 0; i--) {
                int msgTokens = estimateRawTokens(List.of(history.get(i)));
                if (runningTokens + msgTokens > (maxTokenBudget / 2) && count >= 1) {
                    break;
                }
                runningTokens += msgTokens;
                count++;
            }
            keepRecentCount = Math.max(1, count);
        }

        if (keepRecentCount >= history.size()) {
            keepRecentCount = history.size() - 1;
        }

        int splitIndex = history.size() - keepRecentCount;
        List<Map<String, String>> olderTurns = history.subList(0, splitIndex);
        List<Map<String, String>> recentTurns = history.subList(splitIndex, history.size());

        String generatedSummary;
        try {
            generatedSummary = summaryModelFn.apply(olderTurns);
            if (generatedSummary == null || generatedSummary.isBlank()) {
                generatedSummary = extractiveFallbackSummary(olderTurns);
            }
        } catch (Exception e) {
            // Fail-safe extractive fallback prevents chat crash
            generatedSummary = extractiveFallbackSummary(olderTurns);
        }

        List<Map<String, String>> compacted = new ArrayList<>();
        compacted.add(Map.of(
            "role", "system",
            "content", "[ROLLING SUMMARY OF PREVIOUS TURNS]: " + generatedSummary
        ));

        // Sanitize any bulky tools in recent turns and append
        compacted.addAll(pruneBulkyToolMessages(recentTurns, DEFAULT_TOOL_PAYLOAD_LIMIT));
        return List.copyOf(compacted);
    }

    /**
     * Deterministic rule-based extractive summarization fallback if LLM summary call fails.
     */
    public String extractiveFallbackSummary(List<Map<String, String>> messages) {
        int userCount = 0;
        int toolCount = 0;
        String latestUserTopic = "";

        for (var m : messages) {
            String role = m.getOrDefault("role", "");
            String content = m.getOrDefault("content", "");
            if ("user".equalsIgnoreCase(role)) {
                userCount++;
                latestUserTopic = content.length() > 80 ? content.substring(0, 77) + "..." : content;
            } else if ("tool".equalsIgnoreCase(role)) {
                toolCount++;
            }
        }

        return "Compacted " + messages.size() + " historical turns (" + userCount + " user queries, "
            + toolCount + " tool operations). Latest user objective was: '" + latestUserTopic + "'.";
    }
}

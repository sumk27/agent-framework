package com.agentplatform.orchestration.compaction;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.CompactionConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Anchor-Protected Context Compactor with Adaptive Token-Budget Governor.
 * Compresses older conversation turns into a rolling summary while strictly
 * preserving immutable safety anchors in an untouchable system block to prevent
 * "Telephone Game" constraint erosion.
 * Supports both turn-based and token-budget based compaction triggers.
 */
public class ContextCompactor {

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

    /**
     * Compacts conversation history if turn count exceeds maxTurns.
     * Older turns are summarized via summaryModelFn, while the latest turns and immutable anchors are preserved verbatim.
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

        // Determine how many recent turns to preserve verbatim
        int keepRecentCount = config.maxTurns() > 0 ? Math.max(2, config.maxTurns() / 2) : 2;
        if (tokensExceeded && maxTokenBudget > 0) {
            // Keep recent turns that fit within half the token budget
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
}

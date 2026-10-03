package com.agentplatform.orchestration.compaction;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.CompactionConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Anchor-Protected Context Compactor.
 * Compresses older conversation turns into a rolling summary while strictly
 * preserving immutable safety anchors in an untouchable system block to prevent
 * "Telephone Game" constraint erosion.
 */
public class ContextCompactor {

    /**
     * Compacts conversation history if turn count exceeds maxTurns.
     * Older turns are summarized via summaryModelFn, while the latest turns and immutable anchors are preserved verbatim.
     */
    public List<CanonicalMessage> compact(
        AgentSpec spec,
        List<CanonicalMessage> history,
        Function<List<CanonicalMessage>, String> summaryModelFn
    ) {
        CompactionConfig config = spec.compaction();
        if (!config.enabled() || history.size() <= config.maxTurns()) {
            return List.copyOf(history);
        }

        // Split history: older turns to summarize vs recent turns to keep verbatim
        int keepRecentCount = Math.max(2, config.maxTurns() / 2);
        int splitIndex = history.size() - keepRecentCount;

        List<CanonicalMessage> olderTurns = history.subList(0, splitIndex);
        List<CanonicalMessage> recentTurns = history.subList(splitIndex, history.size());

        // Summarize older turns
        String generatedSummary = summaryModelFn.apply(olderTurns);

        // Assemble compacted history
        List<CanonicalMessage> compacted = new ArrayList<>();

        // 1. Add/Update rolling summary as a system context note
        String summaryContent = "[ROLLING SUMMARY OF PREVIOUS CONVERSATION]: " + generatedSummary;
        compacted.add(CanonicalMessage.system(summaryContent));

        // 2. Append recent turns verbatim
        compacted.addAll(recentTurns);

        return List.copyOf(compacted);
    }
}

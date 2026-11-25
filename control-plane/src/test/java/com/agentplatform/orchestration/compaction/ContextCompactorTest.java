package com.agentplatform.orchestration.compaction;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.CompactionConfig;
import com.agentplatform.spec.model.MetadataDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ContextCompactorTest {

    private final ContextCompactor compactor = new ContextCompactor();

    private AgentSpec buildSpecWithCompaction(boolean enabled, int maxTurns, int targetTokens, List<String> anchors) {
        return new AgentSpec(
            "v1", "Agent",
            new MetadataDef("compaction-test-agent", "1.0.0", null, "dev", "test-team", "Test Agent", List.of()),
            "System instructions",
            null,
            null,
            Map.of(),
            List.of(),
            null,
            new CompactionConfig(enabled, "rolling_summary", maxTurns, targetTokens, null, anchors),
            null, null, null, null, null, "tool_calling", null
        );
    }

    @Test
    @DisplayName("Should prune oversized historical tool messages in raw messages")
    void testPruneBulkyToolMessages() {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "user", "content", "Query"));

        StringBuilder hugeJson = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            hugeJson.append("line ").append(i).append(": some very verbose json output data\n");
        }
        messages.add(Map.of("role", "tool", "content", hugeJson.toString()));

        List<Map<String, String>> pruned = compactor.pruneBulkyToolMessages(messages, 200);
        assertEquals(2, pruned.size());
        assertTrue(pruned.get(1).get("content").contains("HISTORICAL TOOL OUTPUT TRUNCATED"));
    }

    @Test
    @DisplayName("Should compact raw messages when turns exceed maxTurns threshold")
    void testCompactRawMessages() {
        AgentSpec spec = buildSpecWithCompaction(true, 4, 1000, List.of("Safety Anchor"));

        List<Map<String, String>> history = new ArrayList<>();
        history.add(Map.of("role", "user", "content", "Query 1"));
        history.add(Map.of("role", "assistant", "content", "Reply 1"));
        history.add(Map.of("role", "user", "content", "Query 2"));
        history.add(Map.of("role", "assistant", "content", "Reply 2"));
        history.add(Map.of("role", "user", "content", "Query 3"));

        List<Map<String, String>> compacted = compactor.compactRawMessages(
            spec,
            history,
            1000,
            older -> "Summarized older queries 1 and 2"
        );

        assertTrue(compacted.size() < history.size());
        assertEquals("system", compacted.get(0).get("role"));
        assertTrue(compacted.get(0).get("content").contains("ROLLING SUMMARY"));
    }
}

package com.agentplatform.orchestration;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.orchestration.cache.TieredPrefixCache;
import com.agentplatform.orchestration.compaction.ContextCompactor;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrchestrationTest {

    private final TieredPrefixCache cache = new TieredPrefixCache();
    private final ContextCompactor compactor = new ContextCompactor();

    @Test
    void shouldBuildTieredPromptAndEnforceCachePolicy() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: support-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            caching:
              enabled: true
              strategy: exact_prefix
              ttlSeconds: 60
            compaction:
              immutableAnchors:
                - "NEVER_DISCLOSE_INTERNAL_IP"
            steps:
              - id: run
                modelClass: default
            tools:
              local:
                - name: my_tool
                  inlineCode: "def run(): pass"
                  description: "test tool"
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        List<CanonicalMessage> history = List.of(
            CanonicalMessage.user("Hello, I need help with my bill.")
        );

        TieredPrefixCache.TieredPrompt tiered = cache.buildTieredPrompt(spec, "tenant-123", "sess-456", history);

        // Assert Tier 1 contains static invariant spec & safety anchor
        assertThat(tiered.tier1StaticSpec()).contains("NEVER_DISCLOSE_INTERNAL_IP");
        assertThat(tiered.tier1StaticSpec()).contains("TOOL [LOCAL]: my_tool");

        // Assert Tier 2 contains session metadata
        assertThat(tiered.tier2SessionMetadata()).contains("Tenant: tenant-123");
        assertThat(tiered.tier2SessionMetadata()).contains("Session: sess-456");

        // Assert Tier 3 contains conversation turn
        assertThat(tiered.tier3TurnHistory()).hasSize(1);

        // Test Caching rules:
        String cacheKey = "prompt_key_1";
        cache.putCache(cacheKey, "Cached answer", 60);

        // 1. Read-only turn: Allowed to fetch from cache
        var readOnlyResult = cache.getCachedResponse(spec, cacheKey, false);
        assertThat(readOnlyResult).isPresent().contains("Cached answer");

        // 2. Mutating turn: STRICTLY BANNED from cache!
        var mutatingResult = cache.getCachedResponse(spec, cacheKey, true);
        assertThat(mutatingResult).isEmpty();
    }

    @Test
    void shouldCompactOlderTurnsWhilePreservingImmutableAnchors() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: compact-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            compaction:
              enabled: true
              maxTurns: 4
              immutableAnchors:
                - "CRITICAL: Do not leak secrets."
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        // Generate 6 turns (exceeding maxTurns = 4)
        List<CanonicalMessage> history = new ArrayList<>();
        history.add(CanonicalMessage.user("Turn 1"));
        history.add(CanonicalMessage.assistant("Turn 2"));
        history.add(CanonicalMessage.user("Turn 3"));
        history.add(CanonicalMessage.assistant("Turn 4"));
        history.add(CanonicalMessage.user("Turn 5"));
        history.add(CanonicalMessage.assistant("Turn 6"));

        List<CanonicalMessage> compacted = compactor.compact(
            spec,
            history,
            olderTurns -> "User asked about Turns 1-4."
        );

        // Compacted list should start with rolling summary
        assertThat(compacted).isNotEmpty();
        assertThat(compacted.get(0).role()).isEqualTo(CanonicalMessage.MessageRole.SYSTEM);
        assertThat(compacted.get(0).content()).contains("ROLLING SUMMARY OF PREVIOUS CONVERSATION");
        assertThat(compacted.get(0).content()).contains("User asked about Turns 1-4.");

        // And end with recent turns verbatim (Turn 5 and Turn 6)
        assertThat(compacted.get(compacted.size() - 2).content()).isEqualTo("Turn 5");
        assertThat(compacted.get(compacted.size() - 1).content()).isEqualTo("Turn 6");
    }

    @Test
    void shouldCompactBasedOnTokenBudgetWhenTurnsAreLow() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: budget-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            compaction:
              enabled: true
              maxTurns: 20
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        // Only 3 turns (far below maxTurns = 20), but large text content (>100 tokens)
        List<CanonicalMessage> history = new ArrayList<>();
        history.add(CanonicalMessage.user("A".repeat(400))); // ~100 tokens
        history.add(CanonicalMessage.assistant("B".repeat(400))); // ~100 tokens
        history.add(CanonicalMessage.user("Recent turn asking for status"));

        // With token budget = 150, compaction should trigger even though turn count (3) < maxTurns (20)
        assertThat(compactor.needsCompaction(spec, history, 150)).isTrue();

        List<CanonicalMessage> compacted = compactor.compactWithTokenBudget(
            spec,
            history,
            150,
            olderTurns -> "Summarized large conversation turns."
        );

        assertThat(compacted).isNotEmpty();
        assertThat(compacted.get(0).content()).contains("ROLLING SUMMARY OF PREVIOUS CONVERSATION");
        assertThat(compacted.get(compacted.size() - 1).content()).isEqualTo("Recent turn asking for status");
    }
}

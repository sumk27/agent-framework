package com.agentplatform.orchestration.cache;

import com.agentplatform.cir.CanonicalMessage;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.CacheConfig;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages tiered prompt prefix caching to maximize LLM provider prefix cache hits.
 * Organizes prompts into deterministic tiers:
 *   Tier 1: Static System Spec & Invariant Tools (Stable prefix)
 *   Tier 2: Session Identity & Static Metadata (Tenant/User bound)
 *   Tier 3: Ephemeral Turn History & Volatile I/O (Dynamic)
 * Strictly enforces that semantic caching is BANNED on mutating/tool-calling turns.
 */
public class TieredPrefixCache {

    private final Map<String, CachedResponse> exactResponseCache = new ConcurrentHashMap<>();
    private final Map<String, CachedResponse> semanticReadonlyCache = new ConcurrentHashMap<>();

    public record CachedResponse(
        String content,
        long createdAtEpochMs,
        long ttlMs
    ) {
        public boolean isExpired() {
            return System.currentTimeMillis() > createdAtEpochMs + ttlMs;
        }
    }

    public record TieredPrompt(
        String tier1StaticSpec,
        String tier2SessionMetadata,
        List<CanonicalMessage> tier3TurnHistory
    ) {
        /**
         * Reconstructs the complete deterministic prompt text.
         */
        public String fullPromptText() {
            StringBuilder sb = new StringBuilder();
            sb.append("=== SYSTEM SPECIFICATION ===\n").append(tier1StaticSpec).append("\n\n");
            sb.append("=== SESSION CONTEXT ===\n").append(tier2SessionMetadata).append("\n\n");
            sb.append("=== CONVERSATION HISTORY ===\n");
            for (var msg : tier3TurnHistory) {
                sb.append(msg.role()).append(": ").append(msg.content()).append("\n");
            }
            return sb.toString();
        }
    }

    /**
     * Builds a tiered prompt preserving stable byte prefixes for provider caching.
     */
    public TieredPrompt buildTieredPrompt(
        AgentSpec spec,
        String tenantId,
        String sessionId,
        List<CanonicalMessage> conversationHistory
    ) {
        // Tier 1: Invariant spec (tools, model instructions, immutable anchors)
        StringBuilder t1 = new StringBuilder();
        t1.append("Agent: ").append(spec.metadata().name()).append(" v").append(spec.metadata().version()).append("\n");
        t1.append("Description: ").append(spec.metadata().description()).append("\n");
        for (var anchor : spec.compaction().immutableAnchors()) {
            t1.append("SAFETY ANCHOR: ").append(anchor).append("\n");
        }
        for (var tool : spec.tools().local()) {
            t1.append("TOOL [LOCAL]: ").append(tool.name()).append(" - ").append(tool.description()).append("\n");
        }
        for (var mcp : spec.tools().mcp()) {
            t1.append("TOOL [MCP:").append(mcp.scope()).append("]: ").append(mcp.name()).append("\n");
        }

        // Tier 2: Static Session Metadata
        String t2 = "Tenant: " + tenantId + " | Session: " + sessionId;

        // Tier 3: Turn History
        return new TieredPrompt(t1.toString().trim(), t2, List.copyOf(conversationHistory));
    }

    /**
     * Attempts to resolve a cached response for read-only conversational turns.
     * Enforces the architectural rule: Mutating/Tool-calling turns can NEVER be served from semantic cache!
     */
    public java.util.Optional<String> getCachedResponse(
        AgentSpec spec,
        String promptKey,
        boolean isTurnMutatingOrToolCalling
    ) {
        CacheConfig config = spec.caching();
        if (!config.enabled()) {
            return java.util.Optional.empty();
        }

        // Rule: NEVER apply semantic or exact cache to mutating turns!
        if (isTurnMutatingOrToolCalling) {
            return java.util.Optional.empty();
        }

        CachedResponse cached = exactResponseCache.get(promptKey);
        if (cached != null && !cached.isExpired()) {
            return java.util.Optional.of(cached.content());
        }

        return java.util.Optional.empty();
    }

    public void putCache(String promptKey, String responseContent, long ttlSeconds) {
        exactResponseCache.put(promptKey, new CachedResponse(
            responseContent,
            System.currentTimeMillis(),
            ttlSeconds * 1000L
        ));
    }

    public void clear() {
        exactResponseCache.clear();
        semanticReadonlyCache.clear();
    }
}

package com.agentplatform.llm.cache;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Autonomous Prompt Cache Governor.
 * Uses hierarchical configuration, token floors, session presence, and O(1) sliding window
 * burst estimation to decide whether attaching prompt cache will save money or create waste.
 */
@Component
public class CacheGovernor {

    private static final Logger log = LoggerFactory.getLogger(CacheGovernor.class);

    private final PromptCacheRuleResolver ruleResolver;
    private final ConcurrentMap<String, SlidingWindowCounter> counters = new ConcurrentHashMap<>();

    public record CacheDecision(
        boolean shouldAttachCache,
        PromptCacheRule resolvedRule,
        String reason
    ) {}

    public CacheGovernor(PromptCacheRuleResolver ruleResolver) {
        this.ruleResolver = ruleResolver;
    }

    /**
     * Evaluates whether prompt caching should be attached to the request.
     */
    public CacheDecision evaluateCacheDecision(
        String tenantId,
        String agentName,
        String provider,
        String modelName,
        int estimatedTokens,
        boolean hasSession,
        @Nullable String cachePolicyOverride
    ) {
        PromptCacheRule rule = ruleResolver.resolve(provider, modelName);

        // 1. Check if provider / model supports prompt caching at all
        if (!rule.supportsPromptCache()) {
            return new CacheDecision(false, rule, "PROVIDER_UNSUPPORTED");
        }

        String effectivePolicy = (cachePolicyOverride != null && !cachePolicyOverride.isBlank())
            ? cachePolicyOverride.trim().toUpperCase()
            : "AUTO";

        // 2. Explicit spec overrides
        if ("NEVER".equals(effectivePolicy) || "DISABLED".equals(effectivePolicy)) {
            return new CacheDecision(false, rule, "EXPLICITLY_DISABLED_BY_SPEC");
        }

        // 3. Provider Token Floor Check (e.g. 1024 for Claude Sonnet / OpenAI, 2048 for Opus, 32768 for Gemini)
        if (estimatedTokens < rule.minTokens()) {
            return new CacheDecision(false, rule, "BELOW_MIN_TOKEN_FLOOR (" + estimatedTokens + " < " + rule.minTokens() + ")");
        }

        if ("ALWAYS".equals(effectivePolicy) || "ENABLED".equals(effectivePolicy)) {
            return new CacheDecision(true, rule, "EXPLICITLY_ENABLED_BY_SPEC");
        }

        // 4. Interactive Session Heuristic (Conversational multi-turn threads always benefit from turn 2+)
        if (hasSession) {
            return new CacheDecision(true, rule, "INTERACTIVE_SESSION_ACTIVE");
        }

        // 5. Sliding Window Burst Estimator for stateless / scheduled invocations
        String counterKey = tenantId + ":" + agentName;
        SlidingWindowCounter counter = counters.computeIfAbsent(
            counterKey,
            k -> new SlidingWindowCounter(rule.slidingWindowSeconds())
        );

        double burstRate = counter.recordAndEstimate();
        if (burstRate >= rule.burstThresholdCount()) {
            log.info("Prompt cache burst activated for agent '{}/{}': estimated rate {} >= threshold {}",
                tenantId, agentName, String.format("%.2f", burstRate), rule.burstThresholdCount());
            return new CacheDecision(true, rule, "BURST_TRAFFIC_ACTIVE (" + String.format("%.2f", burstRate) + " >= " + rule.burstThresholdCount() + ")");
        }

        // Single-shot cold run: skip caching to avoid 25% cache write penalty on an unhit cache
        return new CacheDecision(false, rule, "COLD_SINGLE_SHOT (rate " + String.format("%.2f", burstRate) + " < " + rule.burstThresholdCount() + ")");
    }
}

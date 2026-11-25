package com.agentplatform.llm.cache;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Autonomous, Provider-Aware Prompt Cache Governor.
 * Uses hierarchical configuration, token floors, session presence, provider-specific TTL modes,
 * and economic caching strategies (WRITE_PENALTY_AVERSION, GREEDY_ZERO_RISK, STORAGE_BREAK_EVEN)
 * to guarantee that prompt caching saves money rather than incurring financial waste.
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
     * Evaluates whether prompt caching should be attached to the request based on provider economics.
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
        if (!rule.supportsPromptCache() || rule.strategy() == CacheStrategy.UNSUPPORTED) {
            return new CacheDecision(false, rule, "PROVIDER_UNSUPPORTED");
        }

        String effectivePolicy = (cachePolicyOverride != null && !cachePolicyOverride.isBlank())
            ? cachePolicyOverride.trim().toUpperCase()
            : "AUTO";

        // 2. Explicit spec disable override
        if ("NEVER".equals(effectivePolicy) || "DISABLED".equals(effectivePolicy)) {
            return new CacheDecision(false, rule, "EXPLICITLY_DISABLED_BY_SPEC");
        }

        // 3. Provider Token Floor Check (e.g. 1024 for Sonnet/OpenAI, 2048 for Opus, 32768 for Gemini, 64 for DeepSeek)
        if (estimatedTokens < rule.minTokens()) {
            return new CacheDecision(false, rule, "BELOW_MIN_TOKEN_FLOOR (" + estimatedTokens + " < " + rule.minTokens() + ")");
        }

        // 4. Explicit spec enable override
        if ("ALWAYS".equals(effectivePolicy) || "ENABLED".equals(effectivePolicy)) {
            return new CacheDecision(true, rule, "EXPLICITLY_ENABLED_BY_SPEC");
        }

        // 5. Evaluate based on provider-specific economic strategy
        String counterKey = tenantId + ":" + agentName + ":" + provider.toLowerCase();
        int windowSeconds = rule.slidingWindowSeconds() > 0 ? rule.slidingWindowSeconds() : rule.ttlSeconds();
        SlidingWindowCounter counter = counters.computeIfAbsent(
            counterKey,
            k -> new SlidingWindowCounter(windowSeconds)
        );

        switch (rule.strategy()) {
            case GREEDY_ZERO_RISK -> {
                // OpenAI / DeepSeek: Zero write surcharge, zero storage fee.
                // Immediate upside on subsequent calls with zero downside on cold single-shot calls.
                counter.recordAndEstimate();
                return new CacheDecision(true, rule, "GREEDY_ZERO_RISK (zero write surcharge, free storage)");
            }

            case WRITE_PENALTY_AVERSION -> {
                // Anthropic: +25% write penalty, free storage.
                // Interactive multi-turn sessions always benefit from turn 2+
                if (hasSession) {
                    counter.recordAndEstimate();
                    return new CacheDecision(true, rule, "INTERACTIVE_SESSION_ACTIVE");
                }

                double burstRate = counter.recordAndEstimate();
                if (burstRate >= rule.burstThresholdCount()) {
                    log.info("Prompt cache burst activated for agent '{}/{}' on {}: estimated rate {} >= threshold {}",
                        tenantId, agentName, provider, String.format("%.2f", burstRate), rule.burstThresholdCount());
                    return new CacheDecision(true, rule, "BURST_TRAFFIC_ACTIVE (" + String.format("%.2f", burstRate) + " >= " + rule.burstThresholdCount() + ")");
                }

                // Single-shot cold run: skip caching to avoid 25% cache write penalty on an unhit cache
                return new CacheDecision(false, rule, "COLD_SINGLE_SHOT (rate " + String.format("%.2f", burstRate) + " < " + rule.burstThresholdCount() + ", avoids 25% write surcharge)");
            }

            case STORAGE_BREAK_EVEN -> {
                // Google Gemini: Active hourly storage fee ($4.50/M tokens/hr on Pro, $1.00/M on Flash).
                // Must ensure execution frequency covers hourly storage fee before leasing.
                if (hasSession) {
                    counter.recordAndEstimate();
                    return new CacheDecision(true, rule, "INTERACTIVE_SESSION_ACTIVE (storage amortized across conversation turns)");
                }

                double breakEvenRunsPerHour = rule.calculateHourlyBreakEven();
                double hourlyRate = counter.recordAndEstimateHourlyRate();

                if (hourlyRate >= breakEvenRunsPerHour) {
                    log.info("Gemini storage break-even met for agent '{}/{}': projected rate {} runs/hr >= break-even {}",
                        tenantId, agentName, String.format("%.2f", hourlyRate), String.format("%.2f", breakEvenRunsPerHour));
                    return new CacheDecision(true, rule, "STORAGE_BREAK_EVEN_MET (" + String.format("%.2f", hourlyRate) + " >= " + String.format("%.2f", breakEvenRunsPerHour) + " runs/hr)");
                }

                return new CacheDecision(false, rule, "UNECONOMICAL_STORAGE_COST (" + String.format("%.2f", hourlyRate) + " runs/hr < " + String.format("%.2f", breakEvenRunsPerHour) + " break-even/hr)");
            }

            case UNSUPPORTED -> {
                return new CacheDecision(false, rule, "PROVIDER_UNSUPPORTED");
            }
        }

        return new CacheDecision(false, rule, "DEFAULT_REJECT");
    }
}

package com.agentplatform.llm.cache;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Hierarchical configuration for LLM prompt caching.
 * Maps:
 * 1. Global platform default
 * 2. Provider-level overrides (anthropic, openai, gemini, deepseek, ollama)
 * 3. Model-specific overrides (claude-3-opus, gemini-1.5-pro, etc.)
 */
@Component
@ConfigurationProperties(prefix = "agentplatform.prompt-cache")
public class PromptCacheProperties {

    private boolean enabled = true;
    private PromptCacheRule defaultRule = PromptCacheRule.defaultRule();
    private Map<String, PromptCacheRule> providers = new HashMap<>();
    private Map<String, PromptCacheRule> models = new HashMap<>();

    public PromptCacheProperties() {
        // Anthropic: +25% write penalty, free storage, 5m fixed rolling TTL, requires burst/session
        providers.put("anthropic", new PromptCacheRule(
            1024, 300, 300, 2, 1.25, 0.10, true, true, "anthropic-beta", "prompt-caching-2024-07-31",
            CacheStrategy.WRITE_PENALTY_AVERSION, TtlMode.FIXED_ROLLING, 0.0, 3.00
        ));

        // OpenAI: 0% write surcharge, free storage, 10m implicit server LRU -> aggressive greedy cache
        providers.put("openai", new PromptCacheRule(
            1024, 600, 600, 1, 1.00, 0.50, true, false, null, null,
            CacheStrategy.GREEDY_ZERO_RISK, TtlMode.IMPLICIT_SERVER, 0.0, 2.50
        ));

        // Gemini: 0% write surcharge, $4.50/M/hr storage on Pro, explicit lease TTL, break-even gated
        providers.put("gemini", new PromptCacheRule(
            32768, 3600, 3600, 2, 1.00, 0.25, true, true, null, null,
            CacheStrategy.STORAGE_BREAK_EVEN, TtlMode.EXPLICIT_LEASE, 4.50, 1.25
        ));

        // DeepSeek: 0% write surcharge, 64 token floor, free storage, 90% read discount -> aggressive greedy
        providers.put("deepseek", new PromptCacheRule(
            64, 300, 300, 1, 1.00, 0.10, true, true, null, null,
            CacheStrategy.GREEDY_ZERO_RISK, TtlMode.IMPLICIT_SERVER, 0.0, 0.27
        ));

        providers.put("ollama", PromptCacheRule.unsupported());
        providers.put("local", PromptCacheRule.unsupported());

        // Model-specific overrides
        models.put("claude-3-opus", new PromptCacheRule(
            2048, 300, 300, 2, 1.25, 0.10, true, true, "anthropic-beta", "prompt-caching-2024-07-31",
            CacheStrategy.WRITE_PENALTY_AVERSION, TtlMode.FIXED_ROLLING, 0.0, 15.00
        ));
        models.put("gemini-1.5-pro", new PromptCacheRule(
            32768, 3600, 3600, 2, 1.00, 0.25, true, true, null, null,
            CacheStrategy.STORAGE_BREAK_EVEN, TtlMode.EXPLICIT_LEASE, 4.50, 1.25
        ));
        models.put("gemini-1.5-flash", new PromptCacheRule(
            32768, 3600, 3600, 2, 1.00, 0.25, true, true, null, null,
            CacheStrategy.STORAGE_BREAK_EVEN, TtlMode.EXPLICIT_LEASE, 1.00, 0.075
        ));
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public PromptCacheRule getDefaultRule() {
        return defaultRule;
    }

    public void setDefaultRule(PromptCacheRule defaultRule) {
        this.defaultRule = defaultRule;
    }

    public Map<String, PromptCacheRule> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, PromptCacheRule> providers) {
        this.providers = providers;
    }

    public Map<String, PromptCacheRule> getModels() {
        return models;
    }

    public void setModels(Map<String, PromptCacheRule> models) {
        this.models = models;
    }
}

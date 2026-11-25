package com.agentplatform.llm.cache;

/**
 * Economic decision strategy for prompt caching.
 */
public enum CacheStrategy {
    /**
     * Provider charges zero write surcharge and zero storage fee (e.g. OpenAI, DeepSeek).
     * Platform aggressively caches on the first call if above minimum token threshold.
     */
    GREEDY_ZERO_RISK,

    /**
     * Provider charges a write surcharge (e.g. Anthropic +25%).
     * Requires active conversational session or burst frequency to avoid paying penalty on unhit caches.
     */
    WRITE_PENALTY_AVERSION,

    /**
     * Provider charges an active hourly storage fee (e.g. Google Gemini $4.50/M/hr on Pro).
     * Evaluates whether run frequency per hour generates enough read discount savings to offset storage.
     */
    STORAGE_BREAK_EVEN,

    /**
     * Provider does not support prompt caching API (e.g. Ollama, local models).
     */
    UNSUPPORTED
}

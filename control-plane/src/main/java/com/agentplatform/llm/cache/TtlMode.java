package com.agentplatform.llm.cache;

/**
 * Time-To-Live (TTL) enforcement paradigm supported by the LLM provider.
 */
public enum TtlMode {
    /**
     * Fixed rolling window (e.g. Anthropic Claude strictly 300s).
     * Refreshed on every cache hit. API rejects custom TTL parameters.
     */
    FIXED_ROLLING,

    /**
     * Explicit duration lease (e.g. Google Gemini CachedContent API).
     * Accepts explicit TTL (e.g. 3600s). Incurs active hourly storage fee.
     */
    EXPLICIT_LEASE,

    /**
     * Server-managed implicit LRU eviction (e.g. OpenAI, DeepSeek).
     * Automatic server-side caching with no client TTL parameters.
     */
    IMPLICIT_SERVER,

    /**
     * No TTL or prompt caching support.
     */
    NONE
}

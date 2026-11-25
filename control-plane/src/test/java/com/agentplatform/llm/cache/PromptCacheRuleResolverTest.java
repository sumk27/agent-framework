package com.agentplatform.llm.cache;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PromptCacheRuleResolverTest {

    private final PromptCacheProperties properties = new PromptCacheProperties();
    private final PromptCacheRuleResolver resolver = new PromptCacheRuleResolver(properties);

    @Test
    @DisplayName("Should resolve Anthropic Claude 3.5 Sonnet provider default rule")
    void testResolveAnthropicSonnet() {
        PromptCacheRule rule = resolver.resolve("anthropic", "claude-3-5-sonnet");
        assertTrue(rule.supportsPromptCache());
        assertTrue(rule.supportsToolCaching());
        assertEquals(1024, rule.minTokens());
        assertEquals(300, rule.ttlSeconds());
        assertEquals(1.25, rule.writeCostMultiplier());
        assertEquals(0.10, rule.readCostMultiplier());
        assertEquals("anthropic-beta", rule.headerName());
        assertEquals("prompt-caching-2024-07-31", rule.headerValue());
        assertEquals(CacheStrategy.WRITE_PENALTY_AVERSION, rule.strategy());
        assertEquals(TtlMode.FIXED_ROLLING, rule.ttlMode());
    }

    @Test
    @DisplayName("Should resolve Claude 3 Opus with model-specific min-tokens override (2048)")
    void testResolveClaudeOpus() {
        PromptCacheRule rule = resolver.resolve("anthropic", "claude-3-opus-20240229");
        assertTrue(rule.supportsPromptCache());
        assertEquals(2048, rule.minTokens(), "Opus must require 2048 token floor");
        assertEquals(0.10, rule.readCostMultiplier());
        assertEquals(CacheStrategy.WRITE_PENALTY_AVERSION, rule.strategy());
        assertEquals(TtlMode.FIXED_ROLLING, rule.ttlMode());
    }

    @Test
    @DisplayName("Should resolve Gemini with 32k token floor and calculate storage break-even")
    void testResolveGemini() {
        PromptCacheRule rule = resolver.resolve("gemini", "gemini-1.5-pro");
        assertTrue(rule.supportsPromptCache());
        assertEquals(32768, rule.minTokens(), "Gemini requires 32k token floor");
        assertEquals(3600, rule.ttlSeconds());
        assertEquals(0.25, rule.readCostMultiplier());
        assertEquals(CacheStrategy.STORAGE_BREAK_EVEN, rule.strategy());
        assertEquals(TtlMode.EXPLICIT_LEASE, rule.ttlMode());

        double breakEven = rule.calculateHourlyBreakEven();
        assertEquals(4.8, breakEven, 0.05, "Gemini 1.5 Pro requires 4.8 runs/hr to offset $4.50/M storage fee");
    }

    @Test
    @DisplayName("Should resolve OpenAI with greedy zero-risk strategy and automatic caching")
    void testResolveOpenAI() {
        PromptCacheRule rule = resolver.resolve("openai", "gpt-4o");
        assertTrue(rule.supportsPromptCache());
        assertEquals(1024, rule.minTokens());
        assertEquals(1.00, rule.writeCostMultiplier(), "OpenAI charges no write surcharge");
        assertEquals(0.50, rule.readCostMultiplier(), "OpenAI has 50% read discount");
        assertEquals(CacheStrategy.GREEDY_ZERO_RISK, rule.strategy());
        assertEquals(TtlMode.IMPLICIT_SERVER, rule.ttlMode());
    }

    @Test
    @DisplayName("Should disable prompt caching for local Ollama models")
    void testResolveOllama() {
        PromptCacheRule rule = resolver.resolve("ollama", "llama3.2:1b");
        assertFalse(rule.supportsPromptCache(), "Ollama should not activate remote prompt caching headers");
        assertEquals(CacheStrategy.UNSUPPORTED, rule.strategy());
        assertEquals(TtlMode.NONE, rule.ttlMode());
    }
}

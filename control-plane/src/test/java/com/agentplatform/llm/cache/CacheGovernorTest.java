package com.agentplatform.llm.cache;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CacheGovernorTest {

    private final PromptCacheProperties properties = new PromptCacheProperties();
    private final PromptCacheRuleResolver resolver = new PromptCacheRuleResolver(properties);
    private final CacheGovernor governor = new CacheGovernor(resolver);

    @Test
    @DisplayName("Should reject caching when below provider minToken floor")
    void testBelowTokenFloor() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "default-tenant",
            "support-bot",
            "anthropic",
            "claude-3-5-sonnet",
            500, // Below 1024 floor
            true, // Has session
            "AUTO"
        );

        assertFalse(decision.shouldAttachCache());
        assertTrue(decision.reason().contains("BELOW_MIN_TOKEN_FLOOR"));
    }

    @Test
    @DisplayName("Should activate caching for interactive sessions on Anthropic when above floor")
    void testInteractiveSession() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "default-tenant",
            "support-bot",
            "anthropic",
            "claude-3-5-sonnet",
            2500,
            true, // Has session
            "AUTO"
        );

        assertTrue(decision.shouldAttachCache());
        assertEquals("INTERACTIVE_SESSION_ACTIVE", decision.reason());
    }

    @Test
    @DisplayName("Should suppress caching on Anthropic for cold single-shot calls to prevent 25% write penalty")
    void testColdSingleShotSuppression() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-isolated",
            "nightly-cron-agent",
            "anthropic",
            "claude-3-5-sonnet",
            2500,
            false, // Stateless / no session
            "AUTO"
        );

        // First call arrives cold -> skip cache to save money
        assertFalse(decision.shouldAttachCache());
        assertTrue(decision.reason().contains("COLD_SINGLE_SHOT"));
    }

    @Test
    @DisplayName("Should activate caching on Anthropic when burst rate threshold is reached")
    void testBurstActivation() {
        String agent = "high-freq-webhook-agent";

        // First call: cold
        governor.evaluateCacheDecision("tenant-burst", agent, "anthropic", "claude-3-5-sonnet", 2500, false, "AUTO");

        // Second call within 5m: burst activated!
        CacheGovernor.CacheDecision burstDecision = governor.evaluateCacheDecision(
            "tenant-burst", agent, "anthropic", "claude-3-5-sonnet", 2500, false, "AUTO"
        );

        assertTrue(burstDecision.shouldAttachCache());
        assertTrue(burstDecision.reason().contains("BURST_TRAFFIC_ACTIVE"));
    }

    @Test
    @DisplayName("Should greedily cache on OpenAI on 1st call due to zero write surcharge and free storage")
    void testOpenAiGreedyZeroRiskCaching() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-openai",
            "cron-bot",
            "openai",
            "gpt-4o",
            2500,
            false, // Even without session or prior runs!
            "AUTO"
        );

        assertTrue(decision.shouldAttachCache());
        assertTrue(decision.reason().contains("GREEDY_ZERO_RISK"));
    }

    @Test
    @DisplayName("Should reject Gemini caching when run rate does not cover hourly storage fee")
    void testGeminiStorageBreakEvenUneconomical() {
        // Single run in 1 hour -> 1 run/hr < 4.8 break-even runs/hr
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-gemini-cold",
            "infrequent-bot",
            "gemini",
            "gemini-1.5-pro",
            40000,
            false,
            "AUTO"
        );

        assertFalse(decision.shouldAttachCache());
        assertTrue(decision.reason().contains("UNECONOMICAL_STORAGE_COST"));
    }

    @Test
    @DisplayName("Should activate Gemini caching when run rate meets or exceeds break-even frequency")
    void testGeminiStorageBreakEvenMet() {
        String agent = "frequent-gemini-bot";
        // Execute 5 calls in the 1-hour window to surpass 4.8 runs/hr break-even
        for (int i = 0; i < 4; i++) {
            governor.evaluateCacheDecision("tenant-gemini-burst", agent, "gemini", "gemini-1.5-pro", 40000, false, "AUTO");
        }

        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-gemini-burst", agent, "gemini", "gemini-1.5-pro", 40000, false, "AUTO"
        );

        assertTrue(decision.shouldAttachCache());
        assertTrue(decision.reason().contains("STORAGE_BREAK_EVEN_MET"));
    }

    @Test
    @DisplayName("Should strictly honor NEVER spec override")
    void testSpecPolicyNever() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-test", "bot", "anthropic", "claude-3-5-sonnet", 5000, true, "NEVER"
        );

        assertFalse(decision.shouldAttachCache());
        assertEquals("EXPLICITLY_DISABLED_BY_SPEC", decision.reason());
    }
}

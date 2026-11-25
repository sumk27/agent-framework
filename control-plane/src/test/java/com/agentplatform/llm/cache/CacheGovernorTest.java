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
    @DisplayName("Should activate caching for interactive sessions when above floor")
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
    @DisplayName("Should suppress caching for cold single-shot calls to prevent 25% write penalty")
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
    @DisplayName("Should activate caching when burst rate threshold is reached")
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
    @DisplayName("Should strictly honor NEVER spec override")
    void testSpecPolicyNever() {
        CacheGovernor.CacheDecision decision = governor.evaluateCacheDecision(
            "tenant-test", "bot", "anthropic", "claude-3-5-sonnet", 5000, true, "NEVER"
        );

        assertFalse(decision.shouldAttachCache());
        assertEquals("EXPLICITLY_DISABLED_BY_SPEC", decision.reason());
    }
}

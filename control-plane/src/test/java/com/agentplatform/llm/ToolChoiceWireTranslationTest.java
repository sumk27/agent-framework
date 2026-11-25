package com.agentplatform.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ToolChoiceWireTranslationTest {

    private final DefaultLLMProviderService service = new DefaultLLMProviderService();

    @Test
    @DisplayName("Should translate OpenAI tool choices accurately")
    void testOpenAiToolChoices() {
        assertEquals("auto", service.buildToolChoice("auto", "openai"));
        assertEquals("required", service.buildToolChoice("required", "openai"));
        assertEquals("required", service.buildToolChoice("any", "openai"));
        assertEquals("none", service.buildToolChoice("none", "openai"));

        // Named tool
        Object named = service.buildToolChoice("extract_invoice_data", "openai");
        assertInstanceOf(Map.class, named);
        Map<?, ?> map = (Map<?, ?>) named;
        assertEquals("function", map.get("type"));
        Map<?, ?> fn = (Map<?, ?>) map.get("function");
        assertEquals("extract_invoice_data", fn.get("name"));
    }

    @Test
    @DisplayName("Should translate Anthropic Claude tool choices accurately")
    void testAnthropicToolChoices() {
        assertEquals(Map.of("type", "auto"), service.buildToolChoice("auto", "anthropic"));
        assertEquals(Map.of("type", "any"), service.buildToolChoice("required", "anthropic"));
        assertEquals(Map.of("type", "any"), service.buildToolChoice("any", "anthropic"));
        assertEquals(Map.of("type", "none"), service.buildToolChoice("none", "anthropic"));

        // Named tool
        Object named = service.buildToolChoice("fetch_account_balance", "anthropic");
        assertInstanceOf(Map.class, named);
        Map<?, ?> map = (Map<?, ?>) named;
        assertEquals("tool", map.get("type"));
        assertEquals("fetch_account_balance", map.get("name"));
    }

    @Test
    @DisplayName("Should translate Google Gemini tool choices accurately")
    void testGeminiToolChoices() {
        assertEquals(Map.of("mode", "AUTO"), service.buildToolChoice("auto", "gemini"));
        assertEquals(Map.of("mode", "ANY"), service.buildToolChoice("required", "gemini"));
        assertEquals(Map.of("mode", "NONE"), service.buildToolChoice("none", "gemini"));

        // Named tool
        Object named = service.buildToolChoice("query_customer_db", "gemini");
        assertInstanceOf(Map.class, named);
        Map<?, ?> map = (Map<?, ?>) named;
        assertEquals("ANY", map.get("mode"));
        assertEquals(List.of("query_customer_db"), map.get("allowed_function_names"));
    }
}

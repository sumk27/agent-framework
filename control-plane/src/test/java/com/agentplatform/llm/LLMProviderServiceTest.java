package com.agentplatform.llm;

import com.agentplatform.spec.model.ModelClassDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class LLMProviderServiceTest {

    @Test
    @DisplayName("DefaultLLMProviderService: Synthesizes high-fidelity response with correct token counts and cost")
    void testGenerateSynthesis() {
        DefaultLLMProviderService llm = new DefaultLLMProviderService();
        ModelClassDef modelClass = new ModelClassDef(
            "openai", "gpt-4o-mini", 0.2, 0.9, 1000, List.of(), null
        );

        LLMRequest request = new LLMRequest(
            "What is the capital of France?",
            List.of(Map.of("role", "user", "content", "What is the capital of France?")),
            modelClass,
            "You are a helpful geography assistant.",
            0.2,
            1000
        );

        LLMResponse response = llm.generate(request);

        assertThat(response).isNotNull();
        assertThat(response.content()).contains("France");
        assertThat(response.modelUsed()).isEqualTo("gpt-4o-mini");
        assertThat(response.providerUsed()).isEqualTo("openai");
        assertThat(response.promptTokens()).isGreaterThan(0);
        assertThat(response.completionTokens()).isGreaterThan(0);
        assertThat(response.totalTokens()).isEqualTo(response.promptTokens() + response.completionTokens());
        assertThat(response.costUsd()).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("DefaultLLMProviderService: Ollama provider produces 0.0 USD cost")
    void testOllamaZeroCost() {
        DefaultLLMProviderService llm = new DefaultLLMProviderService();
        ModelClassDef modelClass = new ModelClassDef(
            "ollama", "llama3.2:latest", 0.0, 1.0, 500, List.of(), null
        );

        LLMRequest request = new LLMRequest(
            "Summarize text",
            List.of(),
            modelClass,
            null,
            0.0,
            500
        );

        LLMResponse response = llm.generate(request);
        assertThat(response.costUsd()).isEqualTo(0.0);
        assertThat(response.providerUsed()).isEqualTo("ollama");
    }

    @Test
    @DisplayName("DefaultLLMProviderService: Streams tokens chunk-by-chunk asynchronously")
    void testStreamTokens() throws Exception {
        DefaultLLMProviderService llm = new DefaultLLMProviderService();
        ModelClassDef modelClass = new ModelClassDef(
            "anthropic", "claude-3-5-sonnet", 0.5, 0.95, 200, List.of(), null
        );

        LLMRequest request = new LLMRequest(
            "Explain quantum computing",
            List.of(),
            modelClass,
            null,
            0.5,
            200
        );

        List<String> receivedTokens = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);

        llm.stream(
            request,
            receivedTokens::add,
            latch::countDown,
            err -> latch.countDown()
        );

        boolean finished = latch.await(3, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        assertThat(receivedTokens).isNotEmpty();
    }
}

package com.agentplatform.llm;

import java.util.function.Consumer;

/**
 * Pluggable LLM Provider Service supporting dynamic model class routing,
 * OpenAI/Anthropic/Ollama APIs, and token streaming.
 */
public interface LLMProviderService {

    /**
     * Synchronously generates a completion according to the requested ModelClassDef.
     */
    LLMResponse generate(LLMRequest request);

    /**
     * Streams completion tokens asynchronously via onToken callback.
     */
    void stream(LLMRequest request, Consumer<String> onToken, Runnable onComplete, Consumer<Throwable> onError);
}

package com.agentplatform.llm;

import com.agentplatform.spec.model.ModelClassDef;
import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

public record LLMRequest(
    String prompt,
    List<Map<String, String>> messages,
    ModelClassDef modelClass,
    @Nullable String systemPrompt,
    double temperature,
    int maxTokens,
    @Nullable List<Map<String, Object>> tools,
    @Nullable BiFunction<String, Map<String, Object>, String> toolExecutor
) {
    public LLMRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
        tools = tools != null ? List.copyOf(tools) : null;
    }

    public LLMRequest(
        String prompt,
        List<Map<String, String>> messages,
        ModelClassDef modelClass,
        @Nullable String systemPrompt,
        double temperature,
        int maxTokens
    ) {
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, null, null);
    }

    public LLMRequest(
        String prompt,
        List<Map<String, String>> messages,
        ModelClassDef modelClass,
        @Nullable String systemPrompt,
        double temperature,
        int maxTokens,
        @Nullable List<Map<String, Object>> tools
    ) {
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, tools, null);
    }
}

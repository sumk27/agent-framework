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
    @Nullable BiFunction<String, Map<String, Object>, String> toolExecutor,
    @Nullable String sessionId,
    @Nullable String tenantId,
    @Nullable String agentName,
    @Nullable String cachePolicy,
    @Nullable String toolChoice,
    @Nullable Boolean parallelToolCalls
) {
    public LLMRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
        tools = tools != null ? List.copyOf(tools) : null;
        parallelToolCalls = parallelToolCalls == null ? Boolean.TRUE : parallelToolCalls;
    }

    public LLMRequest(
        String prompt,
        List<Map<String, String>> messages,
        ModelClassDef modelClass,
        @Nullable String systemPrompt,
        double temperature,
        int maxTokens,
        @Nullable List<Map<String, Object>> tools,
        @Nullable BiFunction<String, Map<String, Object>, String> toolExecutor,
        @Nullable String sessionId,
        @Nullable String tenantId,
        @Nullable String agentName,
        @Nullable String cachePolicy
    ) {
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, tools, toolExecutor, sessionId, tenantId, agentName, cachePolicy, null, Boolean.TRUE);
    }

    public LLMRequest(
        String prompt,
        List<Map<String, String>> messages,
        ModelClassDef modelClass,
        @Nullable String systemPrompt,
        double temperature,
        int maxTokens
    ) {
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, null, null, null, null, null, null);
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
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, tools, null, null, null, null, null);
    }

    public LLMRequest(
        String prompt,
        List<Map<String, String>> messages,
        ModelClassDef modelClass,
        @Nullable String systemPrompt,
        double temperature,
        int maxTokens,
        @Nullable List<Map<String, Object>> tools,
        @Nullable BiFunction<String, Map<String, Object>, String> toolExecutor
    ) {
        this(prompt, messages, modelClass, systemPrompt, temperature, maxTokens, tools, toolExecutor, null, null, null, null);
    }
}

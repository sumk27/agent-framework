package com.agentplatform.llm;

import java.util.List;

public record LLMResponse(
    String content,
    String modelUsed,
    String providerUsed,
    int promptTokens,
    int completionTokens,
    int cachedPromptTokens,
    long latencyMs,
    double costUsd,
    List<ToolCall> toolCalls
) {
    public record ToolCall(String id, String functionName, String argumentsJson) {}

    public LLMResponse(
        String content,
        String modelUsed,
        String providerUsed,
        int promptTokens,
        int completionTokens,
        long latencyMs,
        double costUsd
    ) {
        this(content, modelUsed, providerUsed, promptTokens, completionTokens, 0, latencyMs, costUsd, List.of());
    }

    public LLMResponse(
        String content,
        String modelUsed,
        String providerUsed,
        int promptTokens,
        int completionTokens,
        long latencyMs,
        double costUsd,
        List<ToolCall> toolCalls
    ) {
        this(content, modelUsed, providerUsed, promptTokens, completionTokens, 0, latencyMs, costUsd, toolCalls);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }

    public int totalTokens() {
        return promptTokens + completionTokens;
    }

    public double cacheHitRatio() {
        return promptTokens > 0 ? (double) cachedPromptTokens / promptTokens : 0.0;
    }
}

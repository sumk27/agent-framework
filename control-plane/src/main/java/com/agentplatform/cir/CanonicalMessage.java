package com.agentplatform.cir;

import java.util.List;
import java.util.Map;

/**
 * Canonical Intermediate Representation (CIR) for multi-turn conversational messages.
 * Normalizes differences between OpenAI, Anthropic, Gemini, and local models.
 */
public record CanonicalMessage(
    MessageRole role,
    String content,
    String rawReasoning, // Isolated thinking tokens (e.g. from o1 or Claude 3.7 Thinking)
    List<ToolCallPayload> toolCalls,
    String toolCallId
) {
    public CanonicalMessage {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static CanonicalMessage system(String content) {
        return new CanonicalMessage(MessageRole.SYSTEM, content, null, List.of(), null);
    }

    public static CanonicalMessage user(String content) {
        return new CanonicalMessage(MessageRole.USER, content, null, List.of(), null);
    }

    public static CanonicalMessage assistant(String content) {
        return new CanonicalMessage(MessageRole.ASSISTANT, content, null, List.of(), null);
    }

    public static CanonicalMessage assistantWithReasoning(String content, String reasoning) {
        return new CanonicalMessage(MessageRole.ASSISTANT, content, reasoning, List.of(), null);
    }

    public static CanonicalMessage toolResult(String toolCallId, String result) {
        return new CanonicalMessage(MessageRole.TOOL, result, null, List.of(), toolCallId);
    }

    public enum MessageRole {
        SYSTEM, USER, ASSISTANT, TOOL
    }

    public record ToolCallPayload(
        String callId,
        String toolName,
        Map<String, Object> arguments
    ) {
        public ToolCallPayload {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }
}

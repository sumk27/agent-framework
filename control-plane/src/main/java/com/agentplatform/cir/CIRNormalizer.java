package com.agentplatform.cir;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes message streams across LLM providers.
 * Sanitizes proprietary reasoning tokens (<thought>, <thinking>, <think> blocks)
 * across multiple blocks when switching from a REASONING_HEAVY model to a FAST_CHEAP model.
 */
public final class CIRNormalizer {

    private static final Pattern THOUGHT_PATTERN = Pattern.compile(
        "<(?:thought|thinking|think)>([\\s\\S]*?)</(?:thought|thinking|think)>",
        Pattern.CASE_INSENSITIVE
    );

    private CIRNormalizer() {}

    /**
     * Sanitizes reasoning tokens for models that do not support raw thinking blocks.
     */
    public static CanonicalMessage sanitizeForNonReasoningModel(CanonicalMessage message) {
        if (message.role() != CanonicalMessage.MessageRole.ASSISTANT || message.content() == null) {
            return message;
        }

        String content = message.content();
        StringBuilder reasoningBuilder = new StringBuilder();
        if (message.rawReasoning() != null && !message.rawReasoning().isBlank()) {
            reasoningBuilder.append(message.rawReasoning().trim());
        }

        Matcher matcher = THOUGHT_PATTERN.matcher(content);
        while (matcher.find()) {
            if (!reasoningBuilder.isEmpty()) {
                reasoningBuilder.append("\n\n");
            }
            reasoningBuilder.append(matcher.group(1).trim());
        }

        String sanitizedContent = matcher.replaceAll("")
            .replaceAll("(?m)^[ \\t]+$", "") // remove trailing spaces on blank lines
            .replaceAll("\n{3,}", "\n\n")    // collapse excess blank lines
            .trim();

        String finalReasoning = reasoningBuilder.isEmpty() ? null : reasoningBuilder.toString();

        return new CanonicalMessage(
            message.role(),
            sanitizedContent,
            finalReasoning,
            message.toolCalls(),
            message.toolCallId()
        );
    }
}

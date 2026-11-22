package com.agentplatform.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Universal JSON Schema Validator & Self-Correction Feedback Engine.
 * Validates raw model outputs against declared step/agent output schemas and constructs
 * deterministic corrective feedback prompts to guide model self-healing across execution turns.
 */
public class OutputSchemaValidator {

    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)\\s*```", Pattern.CASE_INSENSITIVE);
    private final ObjectMapper objectMapper;

    public OutputSchemaValidator() {
        this(new ObjectMapper());
    }

    public OutputSchemaValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record ValidationResult(
        boolean valid,
        @Nullable JsonNode parsedJson,
        List<String> errors,
        String rawOutput
    ) {
        public static ValidationResult success(JsonNode json, String raw) {
            return new ValidationResult(true, json, List.of(), raw);
        }

        public static ValidationResult failure(List<String> errors, String raw) {
            return new ValidationResult(false, null, List.copyOf(errors), raw);
        }
    }

    public record FeedbackExecutionResult(
        boolean success,
        LLMResponse response,
        int retriesUsed,
        List<String> validationErrors
    ) {}

    /**
     * Extracts and validates structured JSON content against the provided output schema.
     */
    public ValidationResult validate(String rawOutput, Map<String, Object> schema) {
        if (schema.isEmpty()) {
            return ValidationResult.success(null, rawOutput);
        }

        String candidate = extractJsonCandidate(rawOutput);
        JsonNode node;
        try {
            node = objectMapper.readTree(candidate);
        } catch (JsonProcessingException e) {
            return ValidationResult.failure(
                List.of("Output is not valid JSON: " + e.getOriginalMessage()),
                rawOutput
            );
        }

        List<String> errors = new ArrayList<>();

        // 1. Root Type Check
        Object typeVal = schema.get("type");
        if (typeVal != null) {
            String expectedType = String.valueOf(typeVal).toLowerCase(Locale.ROOT);
            if ("object".equals(expectedType) && !node.isObject()) {
                errors.add("Root payload must be a JSON object, but was: " + node.getNodeType());
            } else if ("array".equals(expectedType) && !node.isArray()) {
                errors.add("Root payload must be a JSON array, but was: " + node.getNodeType());
            }
        }

        // 2. Required Fields Check
        Object reqObj = schema.get("required");
        if (reqObj instanceof List<?> list && node.isObject()) {
            for (Object item : list) {
                String reqField = String.valueOf(item);
                if (!node.has(reqField) || node.get(reqField).isNull()) {
                    errors.add("Missing required property: '" + reqField + "'");
                }
            }
        }

        // 3. Properties Validation
        Object propsObj = schema.get("properties");
        if (propsObj instanceof Map<?, ?> propsMap && node.isObject()) {
            for (Map.Entry<?, ?> entry : propsMap.entrySet()) {
                String fieldName = String.valueOf(entry.getKey());
                if (node.has(fieldName) && !node.get(fieldName).isNull()) {
                    JsonNode valNode = node.get(fieldName);
                    if (entry.getValue() instanceof Map<?, ?> fieldDef) {
                        // Check expected field type
                        Object expectedType = fieldDef.get("type");
                        if (expectedType != null) {
                            String typeStr = String.valueOf(expectedType).toLowerCase(Locale.ROOT);
                            if ("string".equals(typeStr) && !valNode.isTextual()) {
                                errors.add("Property '" + fieldName + "' expected type 'string', but found " + valNode.getNodeType());
                            } else if (("number".equals(typeStr) || "float".equals(typeStr)) && !valNode.isNumber()) {
                                errors.add("Property '" + fieldName + "' expected type 'number', but found " + valNode.getNodeType());
                            } else if ("integer".equals(typeStr) && !valNode.isIntegralNumber()) {
                                errors.add("Property '" + fieldName + "' expected type 'integer', but found " + valNode.getNodeType());
                            } else if ("boolean".equals(typeStr) && !valNode.isBoolean()) {
                                errors.add("Property '" + fieldName + "' expected type 'boolean', but found " + valNode.getNodeType());
                            } else if ("array".equals(typeStr) && !valNode.isArray()) {
                                errors.add("Property '" + fieldName + "' expected type 'array', but found " + valNode.getNodeType());
                            } else if ("object".equals(typeStr) && !valNode.isObject()) {
                                errors.add("Property '" + fieldName + "' expected type 'object', but found " + valNode.getNodeType());
                            }
                        }

                        // Check enum constraints
                        Object enumObj = fieldDef.get("enum");
                        if (enumObj instanceof List<?> enumList) {
                            List<String> allowed = enumList.stream().map(String::valueOf).toList();
                            String actualVal = valNode.asText();
                            if (!allowed.contains(actualVal)) {
                                errors.add("Property '" + fieldName + "' value '" + actualVal + "' is not in allowed enum values: " + allowed);
                            }
                        }
                    }
                }
            }
        }

        if (errors.isEmpty()) {
            return ValidationResult.success(node, rawOutput);
        }
        return ValidationResult.failure(errors, rawOutput);
    }

    /**
     * Formats structured feedback prompting the model to repair schema violations.
     */
    public String buildFeedbackPrompt(ValidationResult failure, Map<String, Object> schema) {
        StringBuilder sb = new StringBuilder();
        sb.append("SYSTEM CORRECTION FEEDBACK:\n");
        sb.append("Your previous output failed structured output schema validation:\n");
        for (String err : failure.errors()) {
            sb.append("- ").append(err).append("\n");
        }
        sb.append("\nYou MUST fix these violations and reply with ONLY valid JSON strictly matching this schema:\n");
        try {
            sb.append(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(schema));
        } catch (Exception e) {
            sb.append(schema.toString());
        }
        sb.append("\nDo NOT include conversational preamble, apologies, or explanations outside the JSON.");
        return sb.toString();
    }

    /**
     * Formats structured corrective feedback prompt from error messages and schema.
     */
    public String formatCorrectionPrompt(List<String> errors, Map<String, Object> schema) {
        return buildFeedbackPrompt(ValidationResult.failure(errors, ""), schema);
    }

    /**
     * Executes an LLM request with an automated self-correction feedback loop.
     */
    public FeedbackExecutionResult executeWithFeedback(
        LLMRequest baseRequest,
        LLMProviderService llmService,
        Map<String, Object> outputSchema,
        int maxRetries
    ) {
        LLMResponse initialResponse = llmService.generate(baseRequest);
        if (outputSchema.isEmpty()) {
            return new FeedbackExecutionResult(true, initialResponse, 0, List.of());
        }

        ValidationResult valRes = validate(initialResponse.content(), outputSchema);
        if (valRes.valid()) {
            return new FeedbackExecutionResult(true, initialResponse, 0, List.of());
        }

        LLMResponse currentResponse = initialResponse;
        List<String> lastErrors = valRes.errors();
        int retriesUsed = 0;

        while (retriesUsed < maxRetries) {
            retriesUsed++;
            String feedbackPrompt = buildFeedbackPrompt(valRes, outputSchema);

            LLMRequest retryRequest = new LLMRequest(
                baseRequest.prompt() + "\n\n" + feedbackPrompt,
                baseRequest.messages(),
                baseRequest.modelClass(),
                baseRequest.systemPrompt(),
                baseRequest.temperature(),
                baseRequest.maxTokens(),
                baseRequest.tools()
            );

            currentResponse = llmService.generate(retryRequest);
            valRes = validate(currentResponse.content(), outputSchema);
            if (valRes.valid()) {
                return new FeedbackExecutionResult(true, currentResponse, retriesUsed, List.of());
            }
            lastErrors = valRes.errors();
        }

        return new FeedbackExecutionResult(false, currentResponse, retriesUsed, lastErrors);
    }

    private String extractJsonCandidate(String raw) {
        String trimmed = raw.trim();
        Matcher matcher = CODE_BLOCK_PATTERN.matcher(trimmed);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }

        int startBrace = trimmed.indexOf('{');
        int endBrace = trimmed.lastIndexOf('}');
        if (startBrace != -1 && endBrace > startBrace) {
            return trimmed.substring(startBrace, endBrace + 1).trim();
        }

        int startBracket = trimmed.indexOf('[');
        int endBracket = trimmed.lastIndexOf(']');
        if (startBracket != -1 && endBracket > startBracket) {
            return trimmed.substring(startBracket, endBracket + 1).trim();
        }

        return trimmed;
    }
}

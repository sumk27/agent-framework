package com.agentplatform.llm;

import com.agentplatform.spec.model.ModelClassDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class OutputSchemaValidatorTest {

    private final OutputSchemaValidator validator = new OutputSchemaValidator();

    private final Map<String, Object> supportSchema = Map.of(
        "type", "object",
        "required", List.of("category", "requiresEscalation"),
        "properties", Map.of(
            "category", Map.of(
                "type", "string",
                "enum", List.of("BILLING", "TECH_SUPPORT", "GENERAL")
            ),
            "requiresEscalation", Map.of("type", "boolean"),
            "extractedOrderId", Map.of("type", "string")
        )
    );

    @Test
    @DisplayName("Successfully validates compliant JSON output")
    void testValidJsonComplies() {
        String validOutput = "{\"category\": \"BILLING\", \"requiresEscalation\": false, \"extractedOrderId\": \"ORD-123\"}";
        OutputSchemaValidator.ValidationResult result = validator.validate(validOutput, supportSchema);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.parsedJson()).isNotNull();
        assertThat(result.parsedJson().get("category").asText()).isEqualTo("BILLING");
    }

    @Test
    @DisplayName("Successfully extracts and validates JSON wrapped in markdown code fence")
    void testMarkdownWrappedJson() {
        String wrapped = "Sure, here is the triage assessment:\n```json\n{\"category\": \"TECH_SUPPORT\", \"requiresEscalation\": true}\n```\nLet me know if you need anything else.";
        OutputSchemaValidator.ValidationResult result = validator.validate(wrapped, supportSchema);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.parsedJson().get("requiresEscalation").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("Detects missing required properties")
    void testMissingRequiredProperties() {
        String missingFields = "{\"category\": \"GENERAL\"}";
        OutputSchemaValidator.ValidationResult result = validator.validate(missingFields, supportSchema);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains("Missing required property: 'requiresEscalation'");
    }

    @Test
    @DisplayName("Detects type mismatch and enum violation")
    void testTypeMismatchAndEnumViolation() {
        String invalid = "{\"category\": \"INVALID_CAT\", \"requiresEscalation\": \"false\"}";
        OutputSchemaValidator.ValidationResult result = validator.validate(invalid, supportSchema);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("is not in allowed enum values"));
        assertThat(result.errors()).anyMatch(e -> e.contains("expected type 'boolean', but found STRING"));
    }

    @Test
    @DisplayName("Self-correction feedback loop successfully recovers on retry")
    void testSelfCorrectionFeedbackLoop() {
        AtomicInteger attemptCount = new AtomicInteger(0);

        LLMProviderService mockService = new LLMProviderService() {
            @Override
            public LLMResponse generate(LLMRequest request) {
                int call = attemptCount.incrementAndGet();
                if (call == 1) {
                    // Turn 1: Bad output (missing required field and wrong enum)
                    return new LLMResponse("{\"category\": \"OTHER\"}", "gpt-4o-mini", "openai", 50, 20, 100, 0.001);
                } else {
                    // Turn 2: Self-corrected output based on feedback
                    return new LLMResponse(
                        "{\"category\": \"BILLING\", \"requiresEscalation\": false, \"extractedOrderId\": \"ORD-999\"}",
                        "gpt-4o-mini", "openai", 70, 30, 110, 0.001
                    );
                }
            }

            @Override
            public void stream(LLMRequest request, java.util.function.Consumer<String> onToken, Runnable onComplete, java.util.function.Consumer<Throwable> onError) {
                onComplete.run();
            }
        };

        ModelClassDef modelDef = new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 4096, List.of(), "DEFAULT");
        LLMRequest baseReq = new LLMRequest("Triage order #999", List.of(), modelDef, "Instructions", 0.1, 1024);

        OutputSchemaValidator.FeedbackExecutionResult result = validator.executeWithFeedback(
            baseReq, mockService, supportSchema, 2
        );

        assertThat(result.success()).isTrue();
        assertThat(result.retriesUsed()).isEqualTo(1);
        assertThat(result.validationErrors()).isEmpty();
        assertThat(result.response().content()).contains("ORD-999");
        assertThat(attemptCount.get()).isEqualTo(2);
    }
}

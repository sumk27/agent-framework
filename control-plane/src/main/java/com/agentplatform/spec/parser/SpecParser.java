package com.agentplatform.spec.parser;

import com.agentplatform.spec.model.AgentSpec;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Parses and strictly validates declarative AgentSpec files (YAML/JSON).
 * Catches typos via FAIL_ON_UNKNOWN_PROPERTIES and enforces semantic integrity.
 */
public final class SpecParser {

    private static final ObjectMapper YAML_MAPPER = new ObjectMapper(new YAMLFactory())
        .registerModule(new JavaTimeModule())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

    private static final Validator VALIDATOR;

    static {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            VALIDATOR = factory.getValidator();
        }
    }

    private SpecParser() {}

    public static AgentSpec parseYaml(String yamlContent) throws SpecValidationException {
        try {
            AgentSpec spec = YAML_MAPPER.readValue(yamlContent, AgentSpec.class);
            validate(spec);
            return spec;
        } catch (IOException e) {
            throw new SpecValidationException("Failed to parse YAML content: " + e.getMessage(), e);
        }
    }

    public static AgentSpec parseYaml(File file) throws SpecValidationException {
        try {
            AgentSpec spec = YAML_MAPPER.readValue(file, AgentSpec.class);
            validate(spec);
            return spec;
        } catch (IOException e) {
            throw new SpecValidationException("Failed to read YAML file " + file.getName() + ": " + e.getMessage(), e);
        }
    }

    public static AgentSpec parseYaml(Path path) throws SpecValidationException {
        return parseYaml(path.toFile());
    }

    public static AgentSpec parseJson(String jsonContent) throws SpecValidationException {
        try {
            AgentSpec spec = JSON_MAPPER.readValue(jsonContent, AgentSpec.class);
            validate(spec);
            return spec;
        } catch (IOException e) {
            throw new SpecValidationException("Failed to parse JSON content: " + e.getMessage(), e);
        }
    }

    public static String toYaml(AgentSpec spec) throws IOException {
        return YAML_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(spec);
    }

    public static String toJson(AgentSpec spec) throws IOException {
        return JSON_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(spec);
    }

    private static void validate(AgentSpec spec) throws SpecValidationException {
        if (spec == null) {
            throw new SpecValidationException("AgentSpec must not be null");
        }

        Set<ConstraintViolation<AgentSpec>> violations = VALIDATOR.validate(spec);
        if (!violations.isEmpty()) {
            String errors = violations.stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .collect(Collectors.joining("; "));
            throw new SpecValidationException("AgentSpec validation failed: " + errors);
        }

        // 1. Verify modelClass references in steps
        for (var step : spec.steps()) {
            if (step.directTool() != null && !step.directTool().isBlank()) {
                continue; // Direct tool step executes deterministic tool without an LLM modelClass
            }
            if (step.subagent() != null && !step.subagent().isBlank()) {
                continue; // Subagent step delegates to child workflow without a local LLM modelClass
            }
            if (step.awaitEvent() != null && !step.awaitEvent().isBlank()) {
                continue; // Await-event step pauses for external event without an LLM modelClass
            }
            if (step.modelClass() == null || !spec.modelClasses().containsKey(step.modelClass())) {
                throw new SpecValidationException(String.format(
                    "Step '%s' references undeclared modelClass '%s'. Declared classes: %s",
                    step.id(), step.modelClass(), spec.modelClasses().keySet()
                ));
            }
        }

        // 1.1 Verify trigger types
        for (var trigger : spec.triggers()) {
            String t = trigger.type();
            if (!"kafka".equalsIgnoreCase(t) && !"sqs".equalsIgnoreCase(t) && !"webhook".equalsIgnoreCase(t)) {
                throw new SpecValidationException("Unsupported trigger type: " + t + ". Allowed: kafka, sqs, webhook");
            }
        }

        // 1.2 Verify sink types
        for (var sink : spec.sinks()) {
            String s = sink.type();
            if (!"kafka".equalsIgnoreCase(s) && !"sqs".equalsIgnoreCase(s) && !"sns".equalsIgnoreCase(s) && !"webhook".equalsIgnoreCase(s)) {
                throw new SpecValidationException("Unsupported sink type: " + s + ". Allowed: kafka, sqs, sns, webhook");
            }
        }

        // 2. Verify compaction summary model class
        if (spec.compaction().enabled() && spec.compaction().summaryModelClass() != null) {
            if (!spec.modelClasses().containsKey(spec.compaction().summaryModelClass())) {
                throw new SpecValidationException(String.format(
                    "Compaction summaryModelClass '%s' is not defined in modelClasses: %s",
                    spec.compaction().summaryModelClass(), spec.modelClasses().keySet()
                ));
            }
        }

        // 3. Collect declared tool names and verify completeness
        Set<String> declaredTools = new HashSet<>();
        for (var tool : spec.tools().local()) {
            if (!declaredTools.add(tool.name())) {
                throw new SpecValidationException("Duplicate local tool name: " + tool.name());
            }
            boolean hasEntrypoint = tool.entrypoint() != null && !tool.entrypoint().isBlank();
            boolean hasInline = tool.inlineCode() != null && !tool.inlineCode().isBlank();
            if (!hasEntrypoint && !hasInline) {
                throw new SpecValidationException(String.format(
                    "Local tool '%s' must declare either an entrypoint or inlineCode", tool.name()
                ));
            }
        }
        for (var mcp : spec.tools().mcp()) {
            if (!declaredTools.add(mcp.name())) {
                throw new SpecValidationException("Duplicate MCP tool name: " + mcp.name());
            }
        }
        for (var http : spec.tools().http()) {
            if (!declaredTools.add(http.name())) {
                throw new SpecValidationException("Duplicate HTTP tool name: " + http.name());
            }
        }
        for (String catRef : spec.tools().catalog()) {
            declaredTools.add(catRef);
            String normalized = catRef.replaceFirst("^catalog:", "").replaceFirst("^tools/", "").replaceAll("\\.ya?ml$", "");
            int lastSlash = normalized.lastIndexOf('/');
            if (lastSlash >= 0) {
                normalized = normalized.substring(lastSlash + 1);
            }
            declaredTools.add(normalized);
        }

        // 4. Verify step IDs and tool references
        Set<String> stepIds = new HashSet<>();
        for (var step : spec.steps()) {
            if (!stepIds.add(step.id())) {
                throw new SpecValidationException("Duplicate step ID: " + step.id());
            }
            for (String toolRef : step.tools()) {
                if (!declaredTools.contains(toolRef)) {
                    throw new SpecValidationException(String.format(
                        "Step '%s' references undeclared tool '%s'. Declared tools: %s",
                        step.id(), toolRef, declaredTools
                    ));
                }
            }
        }
    }
}

package com.agentplatform.orchestration.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Structured execution state tree and template expression evaluator (Retool-inspired).
 * Manages runtime scope hierarchy:
 *   - context: execution metadata (runId, agentName, userId, etc.)
 *   - steps.<stepId>.output: structured parsed JSON or scalar step output
 *   - steps.<stepId>.status: execution status (e.g., COMPLETED, FAILED)
 *   - steps.<stepId>.raw: raw string output
 *
 * Supports recursive interpolation of {{ path.to.field }} template expressions across
 * prompts, system prompts, and tool parameter maps.
 */
public class StateTree {

    private static final Pattern TEMPLATE_PATTERN = Pattern.compile("\\{\\{\\s*([^}]+)\\s*\\}\\}");
    private static final Pattern EXACT_EXPR_PATTERN = Pattern.compile("^\\{\\{\\s*([^}]+)\\s*\\}\\}$");

    private final Map<String, Object> context = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> steps = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;

    public StateTree(
        String runId,
        String agentName,
        @Nullable String userId,
        @Nullable String userToken,
        @Nullable ObjectMapper objectMapper
    ) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.context.put("runId", runId);
        this.context.put("agentName", agentName);
        if (userId != null) {
            this.context.put("userId", userId);
        }
        if (userToken != null) {
            this.context.put("userToken", userToken);
        }
    }

    public StateTree(String runId, String agentName) {
        this(runId, agentName, null, null, null);
    }

    public void setContextVariable(String key, Object value) {
        context.put(key, value);
    }

    public @Nullable Object getContextVariable(String key) {
        return context.get(key);
    }

    /**
     * Re-hydrates a StateTree instance from a serialized checkpoint snapshot,
     * binding the state to a new forked runId while preserving historical step outputs and context.
     */
    public static StateTree fromSnapshot(
        Map<String, Object> snapshot,
        String forkedRunId,
        @Nullable ObjectMapper objectMapper
    ) {
        StateTree tree = new StateTree(forkedRunId, "", null, null, objectMapper);
        if (snapshot.get("context") instanceof Map<?, ?> ctx) {
            for (Map.Entry<?, ?> e : ctx.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    tree.context.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        }
        tree.context.put("runId", forkedRunId);

        if (snapshot.get("steps") instanceof Map<?, ?> stepsMap) {
            for (Map.Entry<?, ?> entry : stepsMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() instanceof Map<?, ?> stepData) {
                    Map<String, Object> copy = new ConcurrentHashMap<>();
                    for (Map.Entry<?, ?> sEntry : stepData.entrySet()) {
                        if (sEntry.getKey() != null && sEntry.getValue() != null) {
                            copy.put(String.valueOf(sEntry.getKey()), sEntry.getValue());
                        }
                    }
                    tree.steps.put(String.valueOf(entry.getKey()), copy);
                }
            }
        }
        return tree;
    }

    public void removeStep(String stepId) {
        steps.remove(stepId);
    }

    /**
     * Records the output of a completed step using default 'latest' historyMode.
     */
    public void recordStepOutput(String stepId, @Nullable String rawOutput) {
        recordStepOutput(stepId, rawOutput, "latest");
    }

    /**
     * Records the output of a completed step.
     * Supports configurable history mode ("latest" vs "append") and maintains
     * executionCount alongside an audit iterations list.
     */
    public void recordStepOutput(String stepId, @Nullable String rawOutput, @Nullable String historyMode) {
        String safeRaw = rawOutput != null ? rawOutput : "";
        Object parsedOutput = safeRaw;

        if (!safeRaw.isBlank()) {
            String trimmed = safeRaw.trim();
            if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                try {
                    Object parsed = objectMapper.readValue(trimmed, Object.class);
                    if (parsed != null) {
                        parsedOutput = parsed;
                    }
                } catch (Exception ignored) {
                    parsedOutput = safeRaw;
                }
            }
        }

        Map<String, Object> existingStepData = steps.get(stepId);
        List<Map<String, Object>> iterations;
        if (existingStepData != null && existingStepData.get("iterations") instanceof List<?> list) {
            iterations = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> casted = new HashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        casted.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    iterations.add(casted);
                }
            }
        } else {
            iterations = new ArrayList<>();
        }

        int attemptNumber = iterations.size() + 1;
        Map<String, Object> attemptRecord = new HashMap<>();
        attemptRecord.put("attempt", attemptNumber);
        attemptRecord.put("status", "COMPLETED");
        attemptRecord.put("output", parsedOutput);
        attemptRecord.put("raw", safeRaw);
        iterations.add(attemptRecord);

        Map<String, Object> stepData = new ConcurrentHashMap<>();
        stepData.put("status", "COMPLETED");
        stepData.put("raw", safeRaw);
        stepData.put("executionCount", attemptNumber);
        stepData.put("iterations", iterations);

        boolean isAppend = historyMode != null && (historyMode.equalsIgnoreCase("append") || historyMode.equalsIgnoreCase("list"));
        if (isAppend) {
            List<Object> allOutputs = new ArrayList<>();
            for (Map<String, Object> it : iterations) {
                allOutputs.add(it.get("output"));
            }
            stepData.put("output", allOutputs);
        } else {
            stepData.put("output", parsedOutput);
        }

        steps.put(stepId, stepData);
    }

    /**
     * Records a failure for a step, setting status to FAILED, preserving/updating iterations,
     * and recording error message so subsequent error handlers can inspect it.
     */
    public void recordStepFailure(String stepId, String errorMessage) {
        Map<String, Object> existingStepData = steps.get(stepId);
        List<Map<String, Object>> iterations;
        if (existingStepData != null && existingStepData.get("iterations") instanceof List<?> list) {
            iterations = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> casted = new HashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        casted.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    iterations.add(casted);
                }
            }
        } else {
            iterations = new ArrayList<>();
        }

        int attemptNumber = iterations.size() + 1;
        Map<String, Object> attemptRecord = new HashMap<>();
        attemptRecord.put("attempt", attemptNumber);
        attemptRecord.put("status", "FAILED");
        attemptRecord.put("error", errorMessage);
        iterations.add(attemptRecord);

        Map<String, Object> stepData = new ConcurrentHashMap<>();
        stepData.put("status", "FAILED");
        stepData.put("error", errorMessage);
        stepData.put("executionCount", attemptNumber);
        stepData.put("iterations", iterations);
        stepData.put("raw", "");
        stepData.put("output", Map.of("error", errorMessage, "status", "FAILED"));

        steps.put(stepId, stepData);
    }

    /**
     * Resolves a dotted/bracketed path into the state tree.
     * Examples:
     *   - "context.userId"
     *   - "steps.lookup_order.output.id"
     *   - "steps.fetch_items.output[0].sku"
     */
    public @Nullable Object resolvePath(String path) {
        if (path.isBlank()) {
            return null;
        }

        List<String> tokens = parsePathTokens(path.trim());
        if (tokens.isEmpty()) {
            return null;
        }

        String root = tokens.getFirst();
        Object current;
        if ("context".equals(root)) {
            current = context;
        } else if ("steps".equals(root)) {
            current = steps;
        } else {
            if (context.containsKey(root)) {
                current = context.get(root);
                if (tokens.size() == 1) {
                    return current;
                }
                return traverse(current, tokens.subList(1, tokens.size()));
            } else if (steps.containsKey(root)) {
                current = steps.get(root);
                if (tokens.size() == 1) {
                    return current;
                }
                return traverse(current, tokens.subList(1, tokens.size()));
            }
            return null;
        }

        return traverse(current, tokens.subList(1, tokens.size()));
    }

    private @Nullable Object traverse(@Nullable Object current, List<String> remainingTokens) {
        Object curr = current;
        for (String token : remainingTokens) {
            if (curr == null) {
                return null;
            }
            if (curr instanceof Map<?, ?> map) {
                curr = map.get(token);
            } else if (curr instanceof List<?> list) {
                try {
                    int index = Integer.parseInt(token);
                    if (index >= 0 && index < list.size()) {
                        curr = list.get(index);
                    } else {
                        return null;
                    }
                } catch (NumberFormatException e) {
                    return null;
                }
            } else {
                return null;
            }
        }
        return curr;
    }

    /**
     * Parses a path string with dot and bracket notations into a sequence of lookup tokens.
     */
    public static List<String> parsePathTokens(String path) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inBracket = false;

        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '.') {
                if (!inBracket && !current.isEmpty()) {
                    tokens.add(sanitizeToken(current.toString()));
                    current.setLength(0);
                }
            } else if (c == '[') {
                if (!current.isEmpty()) {
                    tokens.add(sanitizeToken(current.toString()));
                    current.setLength(0);
                }
                inBracket = true;
            } else if (c == ']') {
                if (inBracket && !current.isEmpty()) {
                    tokens.add(sanitizeToken(current.toString()));
                    current.setLength(0);
                }
                inBracket = false;
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            tokens.add(sanitizeToken(current.toString()));
        }
        return tokens;
    }

    private static String sanitizeToken(String raw) {
        String token = raw.trim();
        if ((token.startsWith("'") && token.endsWith("'")) || (token.startsWith("\"") && token.endsWith("\""))) {
            if (token.length() >= 2) {
                return token.substring(1, token.length() - 1);
            }
        }
        return token;
    }

    /**
     * Interpolates template expressions {{ ... }} within a text string.
     */
    public String resolveText(@Nullable String template) {
        if (template == null || !template.contains("{{")) {
            return template != null ? template : "";
        }

        Matcher matcher = TEMPLATE_PATTERN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String expr = matcher.group(1).trim();
            Object resolved = resolvePath(expr);
            String replacement;
            if (resolved == null) {
                replacement = "";
            } else if (resolved instanceof String s) {
                replacement = s;
            } else if (resolved instanceof Number || resolved instanceof Boolean) {
                replacement = String.valueOf(resolved);
            } else {
                try {
                    replacement = objectMapper.writeValueAsString(resolved);
                } catch (JsonProcessingException e) {
                    replacement = String.valueOf(resolved);
                }
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * Resolves an arbitrary object value.
     * If the value is an exact expression "{{ path }}", preserves the native type (e.g. Map, Number, Boolean).
     */
    public @Nullable Object resolveValue(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            Matcher exact = EXACT_EXPR_PATTERN.matcher(s.trim());
            if (exact.matches()) {
                String expr = exact.group(1).trim();
                Object resolved = resolvePath(expr);
                return resolved != null ? resolved : "";
            }
            return resolveText(s);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> resolvedMap = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null) {
                    resolvedMap.put(String.valueOf(entry.getKey()), resolveValue(entry.getValue()));
                }
            }
            return resolvedMap;
        }
        if (value instanceof List<?> list) {
            List<Object> resolvedList = new ArrayList<>(list.size());
            for (Object item : list) {
                resolvedList.add(resolveValue(item));
            }
            return resolvedList;
        }
        return value;
    }

    /**
     * Recursively resolves all template expressions within a parameter map.
     */
    public Map<String, Object> resolveMap(Map<String, Object> map) {
        Object resolved = resolveValue(map);
        if (resolved instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : m.entrySet()) {
                if (entry.getKey() != null) {
                    out.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
            return out;
        }
        return map;
    }

    /**
     * Returns an immutable snapshot copy of the current state tree hierarchy.
     */
    public Map<String, Object> getSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("context", new LinkedHashMap<>(context));
        Map<String, Object> stepsCopy = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> e : steps.entrySet()) {
            stepsCopy.put(e.getKey(), new LinkedHashMap<>(e.getValue()));
        }
        snapshot.put("steps", stepsCopy);
        return Collections.unmodifiableMap(snapshot);
    }
}

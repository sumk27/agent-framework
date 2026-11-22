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

    /**
     * Records the output of a completed step.
     * If the raw output is JSON (object or array), parses it into structured Map/List hierarchy.
     */
    public void recordStepOutput(String stepId, @Nullable String rawOutput) {
        Map<String, Object> stepData = new ConcurrentHashMap<>();
        stepData.put("status", "COMPLETED");
        String safeRaw = rawOutput != null ? rawOutput : "";
        stepData.put("raw", safeRaw);

        if (!safeRaw.isBlank()) {
            String trimmed = safeRaw.trim();
            if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                try {
                    Object parsed = objectMapper.readValue(trimmed, Object.class);
                    if (parsed != null) {
                        stepData.put("output", parsed);
                    } else {
                        stepData.put("output", safeRaw);
                    }
                } catch (Exception ignored) {
                    stepData.put("output", safeRaw);
                }
            } else {
                stepData.put("output", safeRaw);
            }
        } else {
            stepData.put("output", safeRaw);
        }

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

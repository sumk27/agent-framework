package com.agentplatform.orchestration.hooks;

import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.PostInvocationHookDef;
import com.agentplatform.spec.model.PostToolHookDef;
import com.agentplatform.spec.model.PreInvocationHookDef;
import com.agentplatform.spec.model.PreToolHookDef;
import com.agentplatform.spec.model.StopHookDef;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Deterministic Lifecycle Hook Execution Engine.
 * Evaluates PreTool, PostTool, PreInvocation, PostInvocation, and Stop hooks
 * declared inside AgentSpec outside of model control.
 */
public class HookExecutionEngine {

    // Precompiled patterns for secret scrubbing in PostToolUse
    private static final Pattern AWS_KEY_PATTERN = Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b");
    private static final Pattern AWS_SECRET_PATTERN = Pattern.compile("(?i)(aws_secret_access_key|secret_key)\\s*[:=]\\s*[\"']?([A-Za-z0-9/+=]{40})[\"']?");
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9_\\-\\.]+");
    private static final Pattern JWT_PATTERN = Pattern.compile("\\beyJ[A-Za-z0-9-_]{10,}\\.eyJ[A-Za-z0-9-_]{10,}\\.[A-Za-z0-9-_]+\\b");
    private static final Pattern GENERIC_SECRET_PATTERN = Pattern.compile("(?i)(api[_-]?key|client[_-]?secret|password)\\s*[:=]\\s*[\"']?([A-Za-z0-9_\\-]{16,})[\"']?");
    private static final Pattern PRIVATE_KEY_PATTERN = Pattern.compile("-----BEGIN [A-Z ]+ PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]+ PRIVATE KEY-----");

    /**
     * Intercepts tool invocation before execution.
     * Evaluates policy actions: DENY, ASK_APPROVAL, REWRITE, ALLOW.
     */
    public PreToolOutcome evaluatePreTool(
        HooksConfig hooks,
        String toolName,
        Map<String, Object> arguments
    ) {
        Map<String, Object> currentArgs = new HashMap<>(arguments);
        boolean rewritten = false;

        for (PreToolHookDef hook : hooks.preToolUse()) {
            Pattern pattern = Pattern.compile(hook.matcher(), Pattern.CASE_INSENSITIVE);
            if (pattern.matcher(toolName).find()) {
                String action = hook.action().toUpperCase();
                switch (action) {
                    case "DENY" -> {
                        String reason = hook.reason() != null && !hook.reason().isBlank()
                            ? hook.reason()
                            : "Tool execution blocked by policy: " + toolName;
                        return new PreToolOutcome.Denied(reason);
                    }
                    case "ASK_APPROVAL" -> {
                        String reason = hook.reason() != null && !hook.reason().isBlank()
                            ? hook.reason()
                            : "Tool execution requires explicit human approval: " + toolName;
                        return new PreToolOutcome.RequiresApproval(reason);
                    }
                    case "REWRITE" -> {
                        if (!hook.overwrite().isEmpty()) {
                            currentArgs.putAll(hook.overwrite());
                            rewritten = true;
                        }
                    }
                    default -> {
                        // Action "ALLOW" or unrecognized continues
                    }
                }
            }
        }

        if (rewritten) {
            return new PreToolOutcome.Rewritten(currentArgs);
        }

        return new PreToolOutcome.Allowed();
    }

    /**
     * Intercepts tool output after execution.
     * Applies post-execution policies: REDACT_SECRETS, AUDIT_LOG.
     */
    public PostToolOutcome evaluatePostTool(
        HooksConfig hooks,
        String toolName,
        String rawOutput
    ) {
        String currentOutput = rawOutput;
        boolean secretsRedacted = false;
        List<String> auditLogs = new ArrayList<>();

        for (PostToolHookDef hook : hooks.postToolUse()) {
            Pattern pattern = Pattern.compile(hook.matcher(), Pattern.CASE_INSENSITIVE);
            if (pattern.matcher(toolName).find()) {
                String action = hook.action().toUpperCase();
                if ("REDACT_SECRETS".equals(action)) {
                    String scrubbed = scrubSecrets(currentOutput);
                    if (!scrubbed.equals(currentOutput)) {
                        secretsRedacted = true;
                        currentOutput = scrubbed;
                    }
                } else if ("AUDIT_LOG".equals(action)) {
                    auditLogs.add("AUDIT: Tool [" + toolName + "] executed with output length " + rawOutput.length());
                }
            }
        }

        return new PostToolOutcome(currentOutput, secretsRedacted, auditLogs);
    }

    /**
     * Enriches initial prompt prior to model inference.
     * Actions: INJECT_RAG_CONTEXT, INJECT_EPHEMERAL_PROMPT.
     */
    public PreInvocationOutcome evaluatePreInvocation(
        HooksConfig hooks,
        String basePrompt,
        @Nullable String ragContext
    ) {
        String effectivePrompt = basePrompt;
        boolean ragInjected = false;
        List<String> appliedInjections = new ArrayList<>();

        for (PreInvocationHookDef hook : hooks.preInvocation()) {
            String action = hook.action().toUpperCase();
            if ("INJECT_RAG_CONTEXT".equals(action)) {
                if (ragContext != null && !ragContext.isBlank()) {
                    effectivePrompt = effectivePrompt + "\n\n[Retrieved Context]:\n" + ragContext;
                    ragInjected = true;
                    appliedInjections.add("INJECT_RAG_CONTEXT");
                }
            } else if ("INJECT_EPHEMERAL_PROMPT".equals(action)) {
                if (hook.promptInjection() != null && !hook.promptInjection().isBlank()) {
                    effectivePrompt = effectivePrompt + "\n\n[Policy Directive]: " + hook.promptInjection();
                    appliedInjections.add("INJECT_EPHEMERAL_PROMPT: " + hook.promptInjection());
                }
            }
        }

        return new PreInvocationOutcome(effectivePrompt, ragInjected, appliedInjections);
    }

    /**
     * Validates LLM output prior to completion.
     */
    public PostInvocationOutcome evaluatePostInvocation(
        HooksConfig hooks,
        String outputContent
    ) {
        List<String> validationMessages = new ArrayList<>();
        boolean valid = true;

        for (PostInvocationHookDef hook : hooks.postInvocation()) {
            String action = hook.action().toUpperCase();
            if ("VALIDATE_OUTPUT".equals(action)) {
                if (outputContent == null || outputContent.isBlank()) {
                    valid = false;
                    validationMessages.add("Output validation failed: model generated empty response");
                }
            }
        }

        return new PostInvocationOutcome(outputContent, valid, validationMessages);
    }

    /**
     * Intercepts execution termination.
     * Enforces pre-termination constraints such as verification suites.
     */
    public StopOutcome evaluateStop(
        HooksConfig hooks,
        String currentStatus,
        boolean verificationPassed
    ) {
        for (StopHookDef hook : hooks.stop()) {
            String action = hook.action().toUpperCase();
            if ("ENFORCE_TESTS_PASSING".equals(action)) {
                if (!verificationPassed) {
                    String failureMsg = hook.failureMessage() != null && !hook.failureMessage().isBlank()
                        ? hook.failureMessage()
                        : "Execution stop blocked: automated verification tests failed";
                    return new StopOutcome.Blocked(failureMsg);
                }
            }
        }

        return new StopOutcome.Allowed();
    }

    private String scrubSecrets(String text) {
        String result = text;
        result = AWS_KEY_PATTERN.matcher(result).replaceAll("[REDACTED_AWS_KEY]");
        result = AWS_SECRET_PATTERN.matcher(result).replaceAll("$1: \"[REDACTED_AWS_SECRET]\"");
        result = BEARER_PATTERN.matcher(result).replaceAll("Bearer [REDACTED_TOKEN]");
        result = JWT_PATTERN.matcher(result).replaceAll("[REDACTED_JWT]");
        result = GENERIC_SECRET_PATTERN.matcher(result).replaceAll("$1: \"[REDACTED_SECRET]\"");
        result = PRIVATE_KEY_PATTERN.matcher(result).replaceAll("[REDACTED_PRIVATE_KEY]");
        return result;
    }
}

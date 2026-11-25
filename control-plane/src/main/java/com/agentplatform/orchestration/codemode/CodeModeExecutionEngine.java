package com.agentplatform.orchestration.codemode;

import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.mcp.sdk.McpSdkGenerator;
import com.agentplatform.memory.AgentMemoryStore;
import com.agentplatform.memory.InMemoryAgentMemoryStore;
import com.agentplatform.memory.MemoryRBACService;
import com.agentplatform.memory.MemoryRecord;
import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeExecuteResponse;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeValidateResponse;
import com.agentplatform.orchestration.compaction.ToolOutputVirtualizer;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.MCPDef;
import com.agentplatform.spec.model.MemoryClaimDef;
import com.agentplatform.spec.model.ModelClassDef;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Autonomous Code-Mode Execution Engine with Pre-Flight Syntax Validation & Self-Healing Feedback Loops.
 * Executes AI Agent logic programmatically in a secure Python Worker sandbox with live MCP tool binding,
 * capturing tracebacks, local variables, and self-healing syntax/runtime errors iteratively.
 */
public class CodeModeExecutionEngine {

    private static final Logger log = LoggerFactory.getLogger(CodeModeExecutionEngine.class);
    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```(?:python)?\\s*\\n([\\s\\S]*?)```", Pattern.CASE_INSENSITIVE);

    private final RemoteWorkerClient workerClient;
    private final String workerUrl;
    private final McpSdkGenerator sdkGenerator;
    private final HookExecutionEngine hookEngine;
    private final ToolOutputVirtualizer outputVirtualizer;
    private final LLMProviderService llmService;
    private final AgentMemoryStore memoryStore;
    private final MemoryRBACService memoryRBAC;

    public record CodeModeRunResult(
        boolean success,
        String status, // "COMPLETED", "FAILED", "WAITING_APPROVAL"
        String finalOutput,
        int attempts,
        List<String> auditLogs,
        @Nullable Map<String, Object> pendingApproval,
        List<Map<String, Object>> journal,
        @Nullable String lastError,
        @Nullable String executedCode
    ) {
        public CodeModeRunResult(
            boolean success,
            String status,
            String finalOutput,
            int attempts,
            List<String> auditLogs,
            @Nullable Map<String, Object> pendingApproval,
            List<Map<String, Object>> journal,
            @Nullable String lastError
        ) {
            this(success, status, finalOutput, attempts, auditLogs, pendingApproval, journal, lastError, null);
        }
    }

    public CodeModeExecutionEngine(
        RemoteWorkerClient workerClient,
        String workerUrl,
        LLMProviderService llmService,
        @Nullable HookExecutionEngine hookEngine,
        @Nullable ToolOutputVirtualizer outputVirtualizer
    ) {
        this(workerClient, workerUrl, llmService, hookEngine, outputVirtualizer, null, null);
    }

    public CodeModeExecutionEngine(
        RemoteWorkerClient workerClient,
        String workerUrl,
        LLMProviderService llmService,
        @Nullable HookExecutionEngine hookEngine,
        @Nullable ToolOutputVirtualizer outputVirtualizer,
        @Nullable AgentMemoryStore memoryStore,
        @Nullable MemoryRBACService memoryRBAC
    ) {
        this.workerClient = workerClient;
        this.workerUrl = workerUrl.replaceAll("/+$", "");
        this.llmService = llmService;
        this.sdkGenerator = new McpSdkGenerator();
        this.hookEngine = hookEngine != null ? hookEngine : new HookExecutionEngine();
        this.outputVirtualizer = outputVirtualizer != null ? outputVirtualizer : new ToolOutputVirtualizer();
        this.memoryStore = memoryStore != null ? memoryStore : new InMemoryAgentMemoryStore();
        this.memoryRBAC = memoryRBAC != null ? memoryRBAC : new MemoryRBACService();
    }

    /**
     * Executes agent request in Code Mode with strict pre-flight compilation and iterative self-healing loops.
     */
    public CodeModeRunResult executeWithHealing(
        String runId,
        String agentName,
        AgentSpec spec,
        String userPrompt,
        String userId,
        @Nullable String userToken,
        int maxRetries
    ) {
        return executeWithHealing(runId, agentName, spec, userPrompt, userId, userToken, maxRetries, null, null);
    }

    /**
     * Executes or resumes agent request in Code Mode with prior execution journal and approved code.
     */
    public CodeModeRunResult executeWithHealing(
        String runId,
        String agentName,
        AgentSpec spec,
        String userPrompt,
        String userId,
        @Nullable String userToken,
        int maxRetries,
        @Nullable List<Map<String, Object>> priorJournal,
        @Nullable String priorApprovedCode
    ) {
        List<String> auditLogs = new ArrayList<>();
        int attempts = 0;
        int maxAttempts = Math.max(1, Math.min(maxRetries, 5));

        String sdkHeader = sdkGenerator.generateSdkHeader(spec);
        String currentFeedback = null;
        String currentCode = priorApprovedCode;
        List<Map<String, Object>> currentJournal = priorJournal != null ? new ArrayList<>(priorJournal) : new ArrayList<>();

        // Map configured MCP servers for Python Worker binding
        Map<String, Map<String, Object>> mcpServers = new HashMap<>();
        if (spec.tools() != null && spec.tools().mcp() != null) {
            for (MCPDef m : spec.tools().mcp()) {
                Map<String, Object> cfg = new HashMap<>();
                cfg.put("transport", m.transport());
                if (m.url() != null) cfg.put("url", m.url());
                if (m.command() != null) cfg.put("command", m.command());
                if (m.requiredScopes() != null) cfg.put("required_scopes", m.requiredScopes());
                mcpServers.put(m.name(), cfg);
            }
        }

        // Collect approval-required tools
        List<String> approvalRequiredTools = new ArrayList<>();
        if (spec.tools() != null && spec.tools().mcp() != null) {
            for (MCPDef m : spec.tools().mcp()) {
                if (m.requireApproval()) {
                    approvalRequiredTools.add(m.name());
                }
            }
        }

        auditLogs.add("Initiating Code-Mode execution for agent '" + agentName + "' with " + mcpServers.size() + " MCP services bound");

        // Mount Private & Shared Memory Context
        String tenantId = "default-tenant";
        Map<String, Object> memoryContext = null;
        String privPhysKey = null;
        if (spec.memory() != null && spec.memory().enabled()) {
            privPhysKey = memoryRBAC.resolvePhysicalKey(tenantId, agentName, "private");
            Map<String, Object> privState = memoryStore.get(tenantId, privPhysKey)
                .map(MemoryRecord::state)
                .orElse(Map.of());

            Map<String, Object> sharedMemories = new HashMap<>();
            List<String> readOnlyKeys = new ArrayList<>();
            for (MemoryClaimDef claim : spec.memory().claims()) {
                // Pre-flight RBAC validation: throws MemoryAccessDeniedException if unauthorized
                memoryRBAC.validateAgentAccess(spec, claim.key(), MemoryRBACService.MemoryAction.READ, null);
                String sharedPhysKey = memoryRBAC.resolvePhysicalKey(tenantId, agentName, claim.key());
                Map<String, Object> sharedState = memoryStore.get(tenantId, sharedPhysKey)
                    .map(MemoryRecord::state)
                    .orElse(Map.of());
                sharedMemories.put(claim.key(), sharedState);
                if (claim.isReadOnly()) {
                    readOnlyKeys.add(claim.key());
                }
            }

            memoryContext = new HashMap<>();
            memoryContext.put("private", privState);
            memoryContext.put("shared", sharedMemories);
            memoryContext.put("read_only_keys", readOnlyKeys);
            auditLogs.add("Mounted memory context: 1 private namespace, " + sharedMemories.size() + " claimed shared blackboards");
        }

        Instant now = Instant.now();
        Map<String, Object> intervalContext = Map.of(
            "start", now.minusSeconds(3600).toString(),
            "end", now.toString()
        );

        while (attempts < maxAttempts) {
            attempts++;
            if (currentCode == null) {
                auditLogs.add(String.format("Attempt %d/%d: Prompting LLM for Python orchestration script", attempts, maxAttempts));

                String systemPrompt = buildSystemPrompt(spec, sdkHeader, currentFeedback, null);
                ModelClassDef modelClass = resolveModelClass(spec);
                String safePrompt = (userPrompt != null && !userPrompt.isBlank()) ? userPrompt : "Execute code mode task";

                LLMResponse llmResp = llmService.generate(new LLMRequest(
                    safePrompt,
                    List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", safePrompt)
                    ),
                    modelClass,
                    null,
                    0.1,
                    2500
                ));

                currentCode = extractPythonCode(llmResp.content());
                if (currentCode.isBlank()) {
                    auditLogs.add(String.format("Attempt %d produced empty code payload", attempts));
                    currentFeedback = "Your response did not contain a valid ```python code block. Please wrap your Python script in ```python ... ```.";
                    currentCode = null;
                    continue;
                }
            } else {
                auditLogs.add(String.format("Attempt %d/%d: Executing provided script with %d memoized journal entries",
                    attempts, maxAttempts, currentJournal.size()));
            }

            // 1. Pre-Flight Compilation & AST Security Check (Fast Gate < 2ms)
            CodeModeValidateResponse valResp = workerClient.validateCodeMode(workerUrl, currentCode);
            if (!valResp.valid()) {
                String valError = valResp.error() != null ? valResp.error() : "Unknown validation failure";
                auditLogs.add(String.format("Attempt %d rejected by Pre-Flight Gate [%s]: %s", attempts, valResp.stage(), valError));
                currentFeedback = String.format(
                    "Your Python script failed pre-flight %s:\n%s\nPlease correct the syntax/imports so it compiles cleanly.",
                    valResp.stage() != null ? valResp.stage() : "compilation",
                    valError
                );
                currentCode = null;
                continue;
            }

            auditLogs.add(String.format("Attempt %d passed pre-flight compilation cleanly", attempts));

            // 2. Sandboxed Runtime Execution
            CodeModeExecuteResponse execResp;
            if (spec.memory() != null && spec.memory().enabled()) {
                execResp = workerClient.executeCodeMode(
                    workerUrl,
                    currentCode,
                    mcpServers,
                    userId,
                    userToken,
                    approvalRequiredTools,
                    currentJournal,
                    null,
                    30,
                    memoryContext,
                    intervalContext
                );
            } else {
                execResp = workerClient.executeCodeMode(
                    workerUrl,
                    currentCode,
                    mcpServers,
                    userId,
                    userToken,
                    approvalRequiredTools,
                    currentJournal,
                    null,
                    30
                );
            }

            if (execResp == null) {
                auditLogs.add(String.format("Attempt %d failed: Python worker returned null response", attempts));
                currentFeedback = "Execution worker failed to return a response.";
                currentCode = null;
                continue;
            }

            currentJournal = execResp.journal() != null ? execResp.journal() : List.of();

            // 3. Check for Human Approval Interrupt
            if ("WAITING_APPROVAL".equalsIgnoreCase(execResp.status())) {
                auditLogs.add(String.format("Attempt %d paused for Human Approval: %s", attempts, execResp.error()));
                return new CodeModeRunResult(
                    false,
                    "WAITING_APPROVAL",
                    execResp.stdout(),
                    attempts,
                    auditLogs,
                    execResp.pendingApproval(),
                    currentJournal,
                    execResp.error(),
                    currentCode
                );
            }

            // 4. Check for Runtime Success
            if (execResp.success()) {
                auditLogs.add(String.format("Attempt %d executed successfully in %dms with %d tool calls",
                    attempts, execResp.durationMs(), currentJournal.size()));

                // Commit Memory Updates
                if (spec.memory() != null && spec.memory().enabled() && execResp.memoryState() != null && privPhysKey != null) {
                    long ttl = spec.memory().storage().ttlSeconds();
                    boolean saveHistory = spec.memory().storage().saveHistory();
                    int maxSnapshots = spec.memory().storage().maxSnapshots();

                    if (execResp.memoryState().get("private") instanceof Map<?, ?> privUpdate) {
                        Map<String, Object> cleanPriv = new HashMap<>();
                        privUpdate.forEach((k, v) -> cleanPriv.put(String.valueOf(k), v));
                        memoryStore.set(tenantId, privPhysKey, cleanPriv, ttl, runId);
                        if (saveHistory) {
                            memoryStore.appendSnapshot(tenantId, privPhysKey, runId, cleanPriv, maxSnapshots);
                        }
                    }

                    if (execResp.memoryState().get("shared") instanceof Map<?, ?> sharedUpdate) {
                        for (Map.Entry<?, ?> entry : sharedUpdate.entrySet()) {
                            String claimKey = String.valueOf(entry.getKey());
                            if (entry.getValue() instanceof Map<?, ?> updatedMap) {
                                memoryRBAC.validateAgentAccess(spec, claimKey, MemoryRBACService.MemoryAction.WRITE, null);
                                Map<String, Object> cleanShared = new HashMap<>();
                                updatedMap.forEach((k, v) -> cleanShared.put(String.valueOf(k), v));
                                String sharedPhysKey = memoryRBAC.resolvePhysicalKey(tenantId, agentName, claimKey);
                                memoryStore.set(tenantId, sharedPhysKey, cleanShared, ttl, runId);
                                if (saveHistory) {
                                    memoryStore.appendSnapshot(tenantId, sharedPhysKey, runId, cleanShared, maxSnapshots);
                                }
                            }
                        }
                    }
                }

                // Post-Tool Secret Redaction & Virtualization
                HooksConfig hooks = spec.hooks() != null ? spec.hooks() : HooksConfig.empty();
                PostToolOutcome postOutcome = hookEngine.evaluatePostTool(hooks, "code_mode", execResp.stdout());
                ToolOutputVirtualizer.VirtualizedOutput virtualized = outputVirtualizer.virtualize("code_mode", runId, postOutcome.sanitizedOutput());

                return new CodeModeRunResult(
                    true,
                    "COMPLETED",
                    virtualized.displayedOutput(),
                    attempts,
                    auditLogs,
                    null,
                    currentJournal,
                    null,
                    currentCode
                );
            }

            // 5. Runtime Failure -> Prepare Self-Healing Feedback
            String errorMsg = execResp.error() != null ? execResp.error() : "Runtime error";
            String tb = execResp.traceback() != null ? execResp.traceback() : execResp.stderr();
            String localVarsStr = execResp.localVariables() != null ? execResp.localVariables().toString() : "{}";

            auditLogs.add(String.format("Attempt %d runtime error: %s", attempts, errorMsg));
            currentFeedback = String.format(
                "Your Python script failed during execution with error:\n%s\n\nTraceback:\n%s\n\nVariables at crash:\n%s\n\nPlease correct your script to fix this error.",
                errorMsg,
                tb,
                localVarsStr
            );
            currentCode = null;
        }

        auditLogs.add("Code-Mode execution exhausted max retry attempts (" + maxAttempts + ")");
        return new CodeModeRunResult(
            false,
            "FAILED",
            "",
            attempts,
            auditLogs,
            null,
            currentJournal,
            currentFeedback != null ? currentFeedback : "Exhausted retry budget without resolving errors",
            null
        );
    }

    private String buildSystemPrompt(AgentSpec spec, String sdkHeader, @Nullable String feedback, @Nullable String previousCode) {
        StringBuilder sb = new StringBuilder();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            sb.append(spec.instructions()).append("\n\n");
        }

        sb.append(sdkHeader).append("\n");

        if (feedback != null && !feedback.isBlank()) {
            sb.append("\n====================================================================\n");
            sb.append("⚠️ PREVIOUS ATTEMPT FAILED. FIX THE FOLLOWING ISSUES:\n");
            sb.append(feedback).append("\n");
            if (previousCode != null) {
                sb.append("Previous script for reference:\n```python\n").append(previousCode).append("\n```\n");
            }
            sb.append("====================================================================\n");
        }

        sb.append("\nINSTRUCTIONS:\n");
        sb.append("1. Write a complete, self-contained Python script inside ```python ... ``` code block.\n");
        sb.append("2. Use `mcp.<service>.<tool>(**kwargs)` to perform tool operations.\n");
        sb.append("3. Process, loop, and filter data locally in memory.\n");
        sb.append("4. Print only the final distilled answer or report using print().\n");
        sb.append("5. DO NOT import tool services as modules (e.g. NEVER `import <service>`); all tools and services are pre-bound onto `mcp`.\n");

        return sb.toString();
    }

    private ModelClassDef resolveModelClass(AgentSpec spec) {
        if (spec.modelClasses() != null && !spec.modelClasses().isEmpty()) {
            return spec.modelClasses().values().iterator().next();
        }
        return new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 2500, List.of(), null);
    }

    private String extractPythonCode(String raw) {
        Matcher matcher = CODE_BLOCK_PATTERN.matcher(raw);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return raw.trim();
    }
}

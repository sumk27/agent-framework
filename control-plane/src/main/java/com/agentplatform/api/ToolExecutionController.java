package com.agentplatform.api;

import com.agentplatform.builder.CodeBuilderService;
import com.agentplatform.builder.CodeBuilderService.ToolBuildResult;
import com.agentplatform.catalog.ToolCatalogService;
import com.agentplatform.ephemeral.EphemeralStateStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.orchestration.compaction.ToolOutputVirtualizer;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.ToolCollectionDef;
import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Controller dedicated to Tool Execution and Autonomous Code Generation.
 * Provides endpoints for executing tools with hook gating (pre/post-execution,
 * redaction)
 * and synthesizing verified Python tools with self-healing TDD loops.
 */
@RestController
@RequestMapping("/v1")
public class ToolExecutionController {

        private final AgentRepository agentRepo;
        private final GitOpsSyncService gitopsService;
        private final HookExecutionEngine hookEngine;
        private final CodeBuilderService codeBuilderService;
        private final @Nullable ToolCatalogService catalogService;
        private final ToolOutputVirtualizer outputVirtualizer;
        private final @Nullable RemoteWorkerClient workerClient;
        private final String workerEndpoints;
        private final ObjectMapper objectMapper;

        public ToolExecutionController(
                        AgentRepository agentRepo,
                        GitOpsSyncService gitopsService,
                        HookExecutionEngine hookEngine,
                        CodeBuilderService codeBuilderService,
                        @Nullable ToolCatalogService catalogService) {
                this(agentRepo, gitopsService, hookEngine, codeBuilderService, catalogService, null, null,
                                "http://localhost:8000");
        }

        public ToolExecutionController(
                        AgentRepository agentRepo,
                        GitOpsSyncService gitopsService,
                        HookExecutionEngine hookEngine,
                        CodeBuilderService codeBuilderService,
                        @Nullable ToolCatalogService catalogService,
                        @Nullable EphemeralStateStore stateStore) {
                this(agentRepo, gitopsService, hookEngine, codeBuilderService, catalogService, stateStore, null,
                                "http://localhost:8000");
        }

        @Autowired
        public ToolExecutionController(
                        AgentRepository agentRepo,
                        GitOpsSyncService gitopsService,
                        HookExecutionEngine hookEngine,
                        CodeBuilderService codeBuilderService,
                        @Nullable ToolCatalogService catalogService,
                        @Nullable EphemeralStateStore stateStore,
                        @Nullable RemoteWorkerClient workerClient,
                        @Value("${agentplatform.worker.endpoints:http://localhost:8000}") @Nullable String workerEndpoints) {
                this.agentRepo = agentRepo;
                this.gitopsService = gitopsService;
                this.hookEngine = hookEngine;
                this.codeBuilderService = codeBuilderService;
                this.catalogService = catalogService;
                this.outputVirtualizer = new ToolOutputVirtualizer(stateStore);
                this.workerClient = workerClient;
                this.workerEndpoints = (workerEndpoints != null && !workerEndpoints.isBlank())
                                ? workerEndpoints
                                : "http://localhost:8000";
                this.objectMapper = new ObjectMapper();
        }

        private String resolveWorkerEndpoint() {
                if (workerEndpoints.isBlank()) {
                        return "http://localhost:8000";
                }
                String[] parts = workerEndpoints.split(",");
                for (String part : parts) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) {
                                if (workerClient != null && workerClient.checkWorkerLiveness(trimmed)) {
                                        return trimmed;
                                }
                        }
                }
                return parts[0].trim();
        }

        public record ExecuteToolRequest(
                        String toolName,
                        @Nullable Map<String, Object> arguments,
                        @Nullable String runId,
                        @Nullable String userId,
                        @Nullable String userToken) {
        }

        public record ExecuteToolResponse(
                        String toolName,
                        String status, // "EXECUTED", "DENIED", "WAITING_APPROVAL"
                        @Nullable Object output,
                        boolean secretsRedacted,
                        List<String> auditLogs,
                        @Nullable String reason,
                        boolean truncated,
                        @Nullable String scratchRef) {
                public ExecuteToolResponse(
                                String toolName,
                                String status,
                                @Nullable Object output,
                                boolean secretsRedacted,
                                List<String> auditLogs,
                                @Nullable String reason) {
                        this(toolName, status, output, secretsRedacted, auditLogs, reason, false, null);
                }
        }

        public record GenerateToolRequest(
                        String toolName,
                        String taskDescription,
                        @Nullable String requestedInputs,
                        @Nullable Integer maxRetries) {
        }

        public record AttachToolRequest(
                        String toolName,
                        String taskDescription,
                        @Nullable String requestedInputs,
                        @Nullable String branchName,
                        @Nullable Integer maxRetries) {
        }

        public record ImportOpenApiRequest(
                        String apiName,
                        String specContent,
                        @Nullable String baseUrl,
                        @Nullable String authCredentialKeyRef) {
        }

        /**
         * Executes a tool with deterministic Lifecycle Hook gating (PreTool, PostTool,
         * Secret Redaction).
         */
        @PostMapping("/agents/{name}/tools/execute")
        public ResponseEntity<ExecuteToolResponse> executeToolWithHooks(
                        @PathVariable("name") String agentName,
                        @RequestBody ExecuteToolRequest request) {
                String version = gitopsService.getProdHead(agentName)
                                .map(GitOpsSyncService.ProdHead::currentVersion)
                                .orElse("1.0.0");
                Optional<AgentSpec> specOpt = agentRepo.getSpec("default-tenant", agentName, version);
                if (specOpt.isEmpty()) {
                        specOpt = gitopsService.getDevBranch(agentName, "main");
                }
                HooksConfig hooks = specOpt.map(AgentSpec::hooks).orElse(HooksConfig.empty());

                Map<String, Object> args = request.arguments() != null
                                ? new java.util.HashMap<>(request.arguments())
                                : new java.util.HashMap<>();

                // 1. PreTool Hook Interception
                PreToolOutcome preOutcome = hookEngine.evaluatePreTool(hooks, request.toolName(), args);

                switch (preOutcome) {
                        case PreToolOutcome.Denied(var reason) -> {
                                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ExecuteToolResponse(
                                                request.toolName(), "DENIED", null, false, List.of(), reason));
                        }
                        case PreToolOutcome.RequiresApproval(var reason) -> {
                                return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ExecuteToolResponse(
                                                request.toolName(), "WAITING_APPROVAL", null, false, List.of(),
                                                reason));
                        }
                        case PreToolOutcome.Rewritten(var modifiedArgs) -> args.putAll(modifiedArgs);
                        case PreToolOutcome.Allowed() -> {
                        }
                }

                // 2. Tool Execution (mocked or dispatched, including declarative HttpToolDef
                // and LocalToolDef)
                String rawOutput;
                Optional<com.agentplatform.spec.model.HttpToolDef> httpToolOpt = specOpt
                                .map(AgentSpec::tools)
                                .flatMap(t -> t.http().stream()
                                                .filter(h -> h.name().equalsIgnoreCase(request.toolName()))
                                                .findFirst());

                if (httpToolOpt.isEmpty() && catalogService != null) {
                        httpToolOpt = catalogService.resolveHttpTool("default-tenant", request.toolName());
                }

                Optional<LocalToolDef> localToolOpt = specOpt
                                .map(AgentSpec::tools)
                                .flatMap(t -> t.local().stream()
                                                .filter(l -> l.name().equalsIgnoreCase(request.toolName()))
                                                .findFirst());

                if (httpToolOpt.isPresent() && httpToolOpt.get().requireApproval()
                                && !(preOutcome instanceof PreToolOutcome.RequiresApproval)) {
                        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ExecuteToolResponse(
                                        request.toolName(), "WAITING_APPROVAL", null, false, List.of(),
                                        "Tool operation [" + request.toolName() + "] requires human approval"));
                }

                if (localToolOpt.isPresent() && localToolOpt.get().requireApproval()
                                && !(preOutcome instanceof PreToolOutcome.RequiresApproval)) {
                        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ExecuteToolResponse(
                                        request.toolName(), "WAITING_APPROVAL", null, false, List.of(),
                                        "Tool operation [" + request.toolName() + "] requires human approval"));
                }

                if ("read_scratch".equalsIgnoreCase(request.toolName())) {
                        String scratchRef = args.containsKey("scratch_ref") ? String.valueOf(args.get("scratch_ref"))
                                        : (args.containsKey("scratchRef") ? String.valueOf(args.get("scratchRef"))
                                                        : "");
                        int offset = args.containsKey("offset") ? Integer.parseInt(String.valueOf(args.get("offset")))
                                        : 0;
                        int limit = args.containsKey("limit") ? Integer.parseInt(String.valueOf(args.get("limit")))
                                        : 50;

                        Optional<String> slice = outputVirtualizer.readScratchSlice(scratchRef, offset, limit);
                        rawOutput = slice.orElse("No scratch content found for reference: " + scratchRef);
                } else if (args.containsKey("mockOutput")) {
                        rawOutput = String.valueOf(args.get("mockOutput"));
                } else if (httpToolOpt.isPresent()) {
                        com.agentplatform.spec.model.HttpToolDef httpTool = httpToolOpt.get();
                        String resolvedUrl = httpTool.url();
                        for (Map.Entry<String, Object> entry : args.entrySet()) {
                                resolvedUrl = resolvedUrl.replace("{{" + entry.getKey() + "}}",
                                                String.valueOf(entry.getValue()));
                        }
                        rawOutput = "HTTP " + httpTool.method() + " to " + resolvedUrl
                                        + " completed successfully with status 200";
                } else if (localToolOpt.isPresent() && workerClient != null) {
                        LocalToolDef localTool = localToolOpt.get();
                        String targetWorker = resolveWorkerEndpoint();
                        RemoteWorkerClient.ToolExecutionResponse workerResp = workerClient.executeRemoteTool(
                                        targetWorker,
                                        localTool.name(),
                                        localTool.entrypoint(),
                                        localTool.inlineCode(),
                                        args,
                                        30);
                        if (workerResp.success()) {
                                try {
                                        rawOutput = workerResp.output() != null
                                                        ? objectMapper.writeValueAsString(workerResp.output())
                                                        : "{}";
                                } catch (Exception e) {
                                        rawOutput = String.valueOf(workerResp.output());
                                }
                        } else {
                                rawOutput = "Tool execution error: " + (workerResp.error() != null ? workerResp.error()
                                                : "Unknown worker error");
                        }
                } else {
                        rawOutput = "Tool [" + request.toolName() + "] completed successfully with args: " + args;
                }

                // 3. PostTool Hook Interception (Secret Scrubbing & Audit Logging)
                PostToolOutcome postOutcome = hookEngine.evaluatePostTool(hooks, request.toolName(), rawOutput);

                // 4. Tool Output Virtualization (Head/Tail Truncation & Ephemeral Scratch
                // Spilling)
                ToolOutputVirtualizer.VirtualizedOutput virtualized = outputVirtualizer.virtualize(
                                request.toolName(), request.runId(), postOutcome.sanitizedOutput());

                return ResponseEntity.ok(new ExecuteToolResponse(
                                request.toolName(),
                                "EXECUTED",
                                virtualized.displayedOutput(),
                                postOutcome.secretsRedacted(),
                                postOutcome.auditLogs(),
                                null,
                                virtualized.wasTruncated(),
                                virtualized.scratchRef()));
        }

        /**
         * Autonomously generates Python tool implementation, synthesizes strict pytest
         * assertions, scans AST security, and executes self-healing TDD loops in the
         * worker
         * sandbox.
         */
        @PostMapping("/tools/generate")
        public ResponseEntity<ToolBuildResult> generateTool(
                        @RequestBody GenerateToolRequest req) {
                int retries = req.maxRetries() != null ? req.maxRetries() : 3;
                var res = codeBuilderService.buildToolWithStrictTests(
                                req.toolName(), req.taskDescription(), req.requestedInputs(), retries);
                return ResponseEntity.ok(res);
        }

        /**
         * Generates a verified Python tool and attaches it to an agent's specification.
         */
        @PostMapping("/agents/{name}/tools/generate-and-attach")
        public ResponseEntity<?> generateAndAttachTool(
                        @PathVariable("name") String agentName,
                        @RequestBody AttachToolRequest req) {
                String branch = req.branchName() != null ? req.branchName() : "main";
                int retries = req.maxRetries() != null ? req.maxRetries() : 3;

                var buildResult = codeBuilderService.buildToolWithStrictTests(
                                req.toolName(), req.taskDescription(), req.requestedInputs(), retries);

                if (!buildResult.verified()) {
                        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of(
                                        "error", "TOOL_VERIFICATION_FAILED",
                                        "details", buildResult));
                }

                // Attach to agent spec in dev branch
                Optional<AgentSpec> specOpt = gitopsService.getDevBranch(agentName, branch);
                if (specOpt.isEmpty()) {
                        specOpt = agentRepo.getSpec("default-tenant", agentName, "1.0.0");
                }

                if (specOpt.isPresent()) {
                        AgentSpec current = specOpt.get();
                        List<LocalToolDef> localTools = new ArrayList<>(current.tools().local());
                        localTools.removeIf(t -> t.name().equalsIgnoreCase(req.toolName()));
                        localTools.add(new LocalToolDef(
                                        req.toolName(),
                                        null,
                                        buildResult.inlineCode(),
                                        "Autonomously generated & verified tool for: " + req.taskDescription(),
                                        Map.of(),
                                        false,
                                        30,
                                        null));

                        ToolCollectionDef newTools = new ToolCollectionDef(
                                        localTools, current.tools().mcp(), current.tools().http(),
                                        current.tools().catalog());

                        AgentSpec updatedSpec = new AgentSpec(
                                        current.apiVersion(), current.kind(), current.metadata(),
                                        current.instructions(), current.inputSchema(),
                                        current.rbac(), current.modelClasses(), current.steps(), current.caching(),
                                        current.compaction(),
                                        newTools, current.verification(), current.telemetry(), current.hooks(),
                                        current.schedule(), current.executionMode());

                        gitopsService.deployToDev(branch, updatedSpec);
                        return ResponseEntity.ok(Map.of(
                                        "status", "TOOL_ATTACHED",
                                        "agentName", agentName,
                                        "branch", branch,
                                        "toolName", req.toolName(),
                                        "buildResult", buildResult));
                }

                return ResponseEntity.ok(Map.of(
                                "status", "VERIFIED_STANDALONE",
                                "toolName", req.toolName(),
                                "buildResult", buildResult));
        }

        /**
         * Imports an OpenAPI specification (YAML/JSON) dynamically, synthesizing
         * declarative HttpToolDefs
         * with parameter schemas, URL templating, canonical ARNs, and automatic
         * approval gates.
         */
        @PostMapping("/tools/openapi/import")
        public ResponseEntity<?> importOpenApi(
                        @RequestParam(name = "tenantId", defaultValue = "default-tenant") String tenantId,
                        @RequestBody ImportOpenApiRequest req) {
                if (catalogService == null) {
                        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                                        "error", "CATALOG_SERVICE_UNAVAILABLE",
                                        "message", "ToolCatalogService is not configured"));
                }
                try {
                        var result = catalogService.importOpenApi(
                                        tenantId,
                                        req.apiName(),
                                        req.specContent(),
                                        req.baseUrl(),
                                        req.authCredentialKeyRef());
                        return ResponseEntity.ok(result);
                } catch (Exception e) {
                        return ResponseEntity.badRequest().body(Map.of(
                                        "error", "OPENAPI_IMPORT_FAILED",
                                        "message", e.getMessage() != null ? e.getMessage() : "Unknown parsing error"));
                }
        }

        /**
         * Reads a paged slice of a spilled tool output from scratch storage.
         */
        @GetMapping("/tools/scratch")
        public ResponseEntity<?> readScratchSlice(
                        @RequestParam("scratchRef") String scratchRef,
                        @RequestParam(name = "offset", defaultValue = "0") int offset,
                        @RequestParam(name = "limit", defaultValue = "50") int limit) {
                Optional<String> sliceOpt = outputVirtualizer.readScratchSlice(scratchRef, offset, limit);
                if (sliceOpt.isEmpty()) {
                        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                                        "error", "SCRATCH_NOT_FOUND",
                                        "message", "No scratch content found for reference: " + scratchRef));
                }
                return ResponseEntity.ok(Map.of(
                                "scratchRef", scratchRef,
                                "offset", offset,
                                "limit", limit,
                                "content", sliceOpt.get()));
        }
}

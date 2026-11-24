package com.agentplatform.orchestration.codemode;

import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.mcp.sdk.McpSdkGenerator;
import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeExecuteResponse;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeValidateResponse;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CodeModeExecutionEngineTest {

    private RemoteWorkerClient workerClient;
    private LLMProviderService llmService;
    private CodeModeExecutionEngine engine;
    private AgentSpec spec;

    @BeforeEach
    void setUp() {
        workerClient = Mockito.mock(RemoteWorkerClient.class);
        llmService = Mockito.mock(LLMProviderService.class);
        engine = new CodeModeExecutionEngine(workerClient, "http://worker:8000", llmService, null, null);

        List<LocalToolDef> localTools = List.of(new LocalToolDef("calc_vat", null, "def run(): pass", "Calculates VAT", Map.of("properties", Map.of("amount", Map.of("type", "number"))), false, 30, null));
        List<MCPDef> mcpTools = List.of(new MCPDef("postgres", "global", "http", null, "http://pg:8000", Map.of(), List.of(), false, "/health", false));

        spec = new AgentSpec(
            "agentplatform.io/v1",
            "AgentSpec",
            new MetadataDef("finance-agent", "1.0.0", "1.0.0", "prod", "system", "Test agent", List.of()),
            "Execute financial audits.",
            null,
            RBACConfig.defaultOpen(),
            Map.of("fast", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 2000, List.of(), null)),
            List.of(),
            CacheConfig.defaultDisabled(),
            CompactionConfig.defaultDisabled(),
            new ToolCollectionDef(localTools, mcpTools, List.of(), List.of()),
            VerificationConfig.empty(),
            TelemetryConfig.defaultEnabled(),
            HooksConfig.empty(),
            ScheduleConfig.empty(),
            "code_mode"
        );
    }

    @Test
    void testMcpSdkGeneratorGeneratesCleanStubs() {
        McpSdkGenerator generator = new McpSdkGenerator();
        String header = generator.generateSdkHeader(spec);

        assertThat(header).contains("CODE MODE ACTIVE");
        assertThat(header).contains("mcp.postgres");
        assertThat(header).contains("mcp.local.calc_vat(amount)");
        assertThat(header).contains("mcp.search(query: str)");
    }

    @Test
    void testCodeModeExecutionSuccessFirstAttempt() {
        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(
                "```python\nprint('Total: 42')\n```",
                "gpt-4o-mini", "openai", 100, 20, 150, 0.001, List.of()
            ));

        when(workerClient.validateCodeMode(anyString(), anyString()))
            .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

        when(workerClient.executeCodeMode(anyString(), anyString(), anyMap(), anyString(), any(), anyList(), any(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                true, "COMPLETED", "Total: 42", "", 45L,
                List.of(Map.of("service", "postgres", "tool", "query", "result", "ok")),
                Map.of(), null, null, null, null
            ));

        var result = engine.executeWithHealing("run-1", "finance-agent", spec, "Calculate total", "user-1", null, 3);

        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).isEqualTo("Total: 42");
        assertThat(result.attempts()).isEqualTo(1);
        assertThat(result.journal()).hasSize(1);
    }

    @Test
    void testCodeModePreflightHealingLoop() {
        // Attempt 1 produces syntax error, Attempt 2 produces valid code
        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(
                "```python\ndef broken(\n```",
                "gpt-4o-mini", "openai", 100, 20, 150, 0.001, List.of()
            ))
            .thenReturn(new LLMResponse(
                "```python\nprint('Healed Total: 100')\n```",
                "gpt-4o-mini", "openai", 150, 25, 180, 0.001, List.of()
            ));

        when(workerClient.validateCodeMode(anyString(), contains("def broken")))
            .thenReturn(new CodeModeValidateResponse(false, "SYNTAX_ERROR", "SyntaxError on line 1", 1, 0));

        when(workerClient.validateCodeMode(anyString(), contains("Healed Total")))
            .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

        when(workerClient.executeCodeMode(anyString(), contains("Healed Total"), anyMap(), anyString(), any(), anyList(), any(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                true, "COMPLETED", "Healed Total: 100", "", 50L,
                List.of(), Map.of(), null, null, null, null
            ));

        var result = engine.executeWithHealing("run-2", "finance-agent", spec, "Calculate total", "user-1", null, 3);

        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).isEqualTo("Healed Total: 100");
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.auditLogs()).anyMatch(log -> log.contains("rejected by Pre-Flight Gate"));
    }

    @Test
    void testCodeModeRuntimeHealingLoop() {
        // Attempt 1 compiles fine but fails with KeyError at runtime
        // Attempt 2 heals the key and succeeds
        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(
                "```python\nres = mcp.db.query()\nprint(res['wrong_key'])\n```",
                "gpt-4o-mini", "openai", 100, 20, 150, 0.001, List.of()
            ))
            .thenReturn(new LLMResponse(
                "```python\nres = mcp.db.query()\nprint(res['right_key'])\n```",
                "gpt-4o-mini", "openai", 150, 25, 180, 0.001, List.of()
            ));

        when(workerClient.validateCodeMode(anyString(), anyString()))
            .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

        when(workerClient.executeCodeMode(anyString(), contains("wrong_key"), anyMap(), anyString(), any(), anyList(), any(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                false, "FAILED", "", "KeyError: 'wrong_key'", 30L,
                List.of(), Map.of(), "KeyError: 'wrong_key'",
                Map.of("res", "{'right_key': 500}"), "Traceback line 2: KeyError: 'wrong_key'", null
            ));

        when(workerClient.executeCodeMode(anyString(), contains("right_key"), anyMap(), anyString(), any(), anyList(), any(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                true, "COMPLETED", "500", "", 35L,
                List.of(Map.of("service", "db", "tool", "query")), Map.of(), null, null, null, null
            ));

        var result = engine.executeWithHealing("run-3", "finance-agent", spec, "Query DB", "user-1", null, 3);

        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).isEqualTo("500");
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.auditLogs()).anyMatch(log -> log.contains("runtime error: KeyError: 'wrong_key'"));
    }

    @Test
    void testCodeModeApprovalInterruption() {
        when(llmService.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(
                "```python\nmcp.stripe.refund(id='ch_123')\n```",
                "gpt-4o-mini", "openai", 100, 20, 150, 0.001, List.of()
            ));

        when(workerClient.validateCodeMode(anyString(), anyString()))
            .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

        when(workerClient.executeCodeMode(anyString(), anyString(), anyMap(), anyString(), any(), anyList(), any(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                false, "WAITING_APPROVAL", "", "", 20L,
                List.of(), Map.of(), "Tool stripe.refund requires human approval",
                null, null, Map.of("service", "stripe", "tool", "refund", "arguments", Map.of("id", "ch_123"))
            ));

        var result = engine.executeWithHealing("run-4", "finance-agent", spec, "Refund charge", "user-1", null, 3);

        assertThat(result.success()).isFalse();
        assertThat(result.status()).isEqualTo("WAITING_APPROVAL");
        assertThat(result.pendingApproval()).isNotNull();
        assertThat(result.pendingApproval()).containsEntry("service", "stripe");
    }

    @Test
    void testCodeModeResumeAfterApprovalWithJournal() {
        String approvedCode = "mcp.stripe.refund(id='ch_123')\nprint('Refunded')";
        List<Map<String, Object>> priorJournal = List.of(
            Map.of("service", "stripe", "tool", "refund", "output", Map.of("status", "refunded"))
        );

        when(workerClient.validateCodeMode(anyString(), anyString()))
            .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

        when(workerClient.executeCodeMode(anyString(), eq(approvedCode), anyMap(), anyString(), any(), anyList(), anyList(), any(), anyInt()))
            .thenReturn(new CodeModeExecuteResponse(
                true, "COMPLETED", "Refunded", "", 25L,
                priorJournal, Map.of(), null, null, null, null
            ));

        var result = engine.executeWithHealing(
            "run-resume", "finance-agent", spec, "Refund charge", "user-1", null, 3,
            priorJournal, approvedCode
        );

        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.finalOutput()).isEqualTo("Refunded");
        assertThat(result.attempts()).isEqualTo(1);
        verify(llmService, never()).generate(any());
    }
}

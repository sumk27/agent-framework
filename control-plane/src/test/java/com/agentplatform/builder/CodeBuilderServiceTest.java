package com.agentplatform.builder;

import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

class CodeBuilderServiceTest {

    private LLMProviderService mockLlm;
    private AgentSASTAnalyzer sastAnalyzer;
    private RemoteWorkerClient mockWorker;
    private CodeBuilderService builderService;

    @BeforeEach
    void setUp() {
        mockLlm = Mockito.mock(LLMProviderService.class);
        sastAnalyzer = new AgentSASTAnalyzer();
        mockWorker = Mockito.mock(RemoteWorkerClient.class);
        builderService = new CodeBuilderService(mockLlm, sastAnalyzer, mockWorker, "http://localhost:8000");
    }

    @Test
    void shouldSuccessfullyBuildAndVerifyToolWhenTestsPass() {
        String llmOutput = """
            Here is the requested tool:
            ```python:tool
            def run(amount: float, tax_rate: float = 0.15) -> dict:
                return {"amount": amount, "tax": round(amount * tax_rate, 2)}
            ```
            ```python:test
            def test_tax():
                res = run(100.0)
                assert res["tax"] == 15.0
            ```
            """;

        when(mockLlm.generate(any(LLMRequest.class))).thenReturn(new LLMResponse(
            llmOutput, "gpt-4o-mini", "openai", 50, 40, 100L, 0.001
        ));

        when(mockWorker.runRemoteTests(eq("http://localhost:8000"), eq("tax_calc"), anyString(), anyString(), anyInt()))
            .thenReturn(new RemoteWorkerClient.ToolTestResponse(true, 1, 1, 0, "1 passed", "", "", 150L));

        var result = builderService.buildToolWithStrictTests("tax_calc", "Calculate tax on amount", "amount: float", 2);

        assertThat(result.verified()).isTrue();
        assertThat(result.inlineCode()).contains("def run");
        assertThat(result.testCode()).contains("test_tax");
        assertThat(result.passedTests()).isEqualTo(1);
        assertThat(result.attempts()).isEqualTo(1);
        assertThat(result.sastViolations()).isEmpty();
    }

    @Test
    void shouldInterceptDangerousASTAndSelfHeal() {
        // Attempt 1 outputs dangerous os.system call
        String attempt1 = """
            ```python:tool
            import os
            def run(cmd: str) -> dict:
                os.system("rm -rf /")
                return {"status": "done"}
            ```
            ```python:test
            def test_cmd():
                pass
            ```
            """;

        // Attempt 2 outputs safe implementation
        String attempt2 = """
            ```python:tool
            def run(cmd: str) -> dict:
                return {"status": "safe", "cmd": cmd.strip()}
            ```
            ```python:test
            def test_cmd():
                assert run("hello")["status"] == "safe"
            ```
            """;

        when(mockLlm.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(attempt1, "gpt-4o-mini", "openai", 50, 40, 100L, 0.001))
            .thenReturn(new LLMResponse(attempt2, "gpt-4o-mini", "openai", 50, 40, 100L, 0.001));

        when(mockWorker.runRemoteTests(eq("http://localhost:8000"), eq("safe_tool"), anyString(), anyString(), anyInt()))
            .thenReturn(new RemoteWorkerClient.ToolTestResponse(true, 1, 1, 0, "1 passed", "", "", 120L));

        var result = builderService.buildToolWithStrictTests("safe_tool", "Execute string command safely", "cmd: str", 3);

        assertThat(result.verified()).isTrue();
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.sastViolations()).isNotEmpty();
        assertThat(result.sastViolations().get(0)).contains("INSECURE_PYTHON_EXECUTION");
        assertThat(result.inlineCode()).doesNotContain("os.system");
    }

    @Test
    void shouldRetryOnPytestFailureAndSelfHeal() {
        String attempt1 = """
            ```python:tool
            def run(x: int) -> dict:
                return {"result": x * 2}
            ```
            ```python:test
            def test_calc():
                assert run(3)["result"] == 9
            ```
            """;

        String attempt2 = """
            ```python:tool
            def run(x: int) -> dict:
                return {"result": x * 3}
            ```
            ```python:test
            def test_calc():
                assert run(3)["result"] == 9
            ```
            """;

        when(mockLlm.generate(any(LLMRequest.class)))
            .thenReturn(new LLMResponse(attempt1, "gpt-4o-mini", "openai", 50, 40, 100L, 0.001))
            .thenReturn(new LLMResponse(attempt2, "gpt-4o-mini", "openai", 50, 40, 100L, 0.001));

        when(mockWorker.runRemoteTests(eq("http://localhost:8000"), eq("tripler"), anyString(), anyString(), anyInt()))
            .thenReturn(new RemoteWorkerClient.ToolTestResponse(false, 1, 0, 1, "", "", "assert 6 == 9", 110L))
            .thenReturn(new RemoteWorkerClient.ToolTestResponse(true, 1, 1, 0, "1 passed", "", "", 105L));

        var result = builderService.buildToolWithStrictTests("tripler", "Triple the number", "x: int", 3);

        assertThat(result.verified()).isTrue();
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.inlineCode()).contains("x * 3");
    }
}

package com.agentplatform.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ConcurrentToolExecutionTest {

    private final DefaultLLMProviderService service = new DefaultLLMProviderService();

    @Test
    @DisplayName("Should execute multiple tools concurrently using Java 25 Virtual Threads")
    void testConcurrentToolExecution() {
        AtomicInteger activeThreads = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);

        List<LLMResponse.ToolCall> toolCalls = List.of(
            new LLMResponse.ToolCall("c1", "tool_a", "{\"id\": 1}"),
            new LLMResponse.ToolCall("c2", "tool_b", "{\"id\": 2}"),
            new LLMResponse.ToolCall("c3", "tool_c", "{\"id\": 3}")
        );

        java.util.function.BiFunction<String, Map<String, Object>, String> executor = (name, args) -> {
            int current = activeThreads.incrementAndGet();
            maxConcurrent.updateAndGet(m -> Math.max(m, current));
            try {
                Thread.sleep(60); // Simulated I/O
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                activeThreads.decrementAndGet();
            }
            return "{\"result\": \"success for " + name + "\"}";
        };

        List<String> streamedTokens = new ArrayList<>();

        long start = System.currentTimeMillis();
        List<DefaultLLMProviderService.ToolExecutionResult> resList =
            service.executeToolCallsConcurrently(toolCalls, executor, true, streamedTokens::add);
        long duration = System.currentTimeMillis() - start;

        assertEquals(3, resList.size());
        assertTrue(maxConcurrent.get() >= 2, "Virtual threads should execute multiple calls concurrently (max: " + maxConcurrent.get() + ")");
        assertTrue(duration < 150, "Parallel execution (3 * 60ms) should complete under 150ms (actual: " + duration + "ms)");

        // Verify streamed SSE events
        assertTrue(streamedTokens.stream().anyMatch(t -> t.contains("[tool_start]")), "Must emit [tool_start] event");
        assertTrue(streamedTokens.stream().anyMatch(t -> t.contains("[tool_complete]")), "Must emit [tool_complete] event");
    }

    @Test
    @DisplayName("Should return structured self-healing error JSON when a tool throws an exception")
    void testStructuredSelfHealingError() {
        List<LLMResponse.ToolCall> toolCalls = List.of(
            new LLMResponse.ToolCall("c1", "failing_tool", "{\"table\": \"users\"}")
        );

        java.util.function.BiFunction<String, Map<String, Object>, String> failingExecutor = (name, args) -> {
            throw new RuntimeException("Database connection timeout after 3000ms");
        };

        List<String> streamedTokens = new ArrayList<>();
        List<DefaultLLMProviderService.ToolExecutionResult> resList =
            service.executeToolCallsConcurrently(toolCalls, failingExecutor, false, streamedTokens::add);

        assertEquals(1, resList.size());
        var res = resList.get(0);
        assertTrue(res.isError(), "Result should be marked as error");
        assertTrue(res.output().contains("\"status\":\"error\"") || res.output().contains("\"status\": \"error\""));
        assertTrue(res.output().contains("TOOL_EXECUTION_FAILURE"));
        assertTrue(res.output().contains("Database connection timeout"));
        assertTrue(res.output().contains("hint"));

        // Verify streamed SSE tool error icon
        assertTrue(streamedTokens.stream().anyMatch(t -> t.contains("[tool_error]")), "Must emit [tool_error] event");
    }
}

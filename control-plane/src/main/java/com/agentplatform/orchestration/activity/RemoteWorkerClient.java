package com.agentplatform.orchestration.activity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * High-performance HTTP client for dispatching tool execution, MCP invocation,
 * and health check probes to distributed Python Worker nodes across the cluster.
 * Optimized for Java 25 Virtual Threads.
 */
public class RemoteWorkerClient {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public record WorkerHealthResponse(boolean healthy, int statusCode, @Nullable String details, @Nullable String error) {}
    public record ToolExecutionResponse(boolean success, @Nullable Object output, @Nullable String error, long durationMs) {}
    public record ToolTestResponse(
        boolean passed,
        int totalTests,
        int passedTests,
        int failedTests,
        String stdout,
        String stderr,
        String traceback,
        long durationMs
    ) {}

    public RemoteWorkerClient() {
        this(HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build(),
            new ObjectMapper());
    }

    public RemoteWorkerClient(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    /**
     * Probes node liveness of a Python worker container/pod.
     */
    public boolean checkWorkerLiveness(String workerBaseUrl) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(workerBaseUrl.replaceAll("/+$", "") + "/health"))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Dispatches a pre-deployment health check for an internal Python tool to a remote worker node.
     */
    public WorkerHealthResponse checkToolHealth(String workerBaseUrl, String name, String healthCheckEntrypoint) {
        try {
            Map<String, Object> payload = Map.of(
                "name", name,
                "health_check_entrypoint", healthCheckEntrypoint
            );
            String json = objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(workerBaseUrl.replaceAll("/+$", "") + "/v1/tools/health"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                Map<?, ?> map = objectMapper.readValue(response.body(), Map.class);
                boolean healthy = Boolean.TRUE.equals(map.get("healthy"));
                int code = map.get("statusCode") instanceof Number num ? num.intValue() : 200;
                String err = map.get("error") != null ? map.get("error").toString() : null;
                return new WorkerHealthResponse(healthy, code, response.body(), err);
            }
            return new WorkerHealthResponse(false, response.statusCode(), null, "HTTP " + response.statusCode());
        } catch (Exception e) {
            return new WorkerHealthResponse(false, 500, null, e.getMessage());
        }
    }

    /**
     * Dispatches a pre-deployment health check for an MCP server to a remote worker node.
     */
    public WorkerHealthResponse checkMcpHealth(
        String workerBaseUrl,
        String name,
        String transport,
        @Nullable String url,
        @Nullable String command,
        String healthPath,
        @Nullable String authToken
    ) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("name", name);
            payload.put("transport", transport);
            if (url != null) payload.put("url", url);
            if (command != null) payload.put("command", command);
            payload.put("health_path", healthPath);
            if (authToken != null) payload.put("auth_token", authToken);

            String json = objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(workerBaseUrl.replaceAll("/+$", "") + "/v1/mcp/health"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                Map<?, ?> map = objectMapper.readValue(response.body(), Map.class);
                boolean healthy = Boolean.TRUE.equals(map.get("healthy"));
                int code = map.get("statusCode") instanceof Number num ? num.intValue() : 200;
                String err = map.get("error") != null ? map.get("error").toString() : null;
                return new WorkerHealthResponse(healthy, code, response.body(), err);
            }
            return new WorkerHealthResponse(false, response.statusCode(), null, "HTTP " + response.statusCode());
        } catch (Exception e) {
            return new WorkerHealthResponse(false, 500, null, e.getMessage());
        }
    }

    /**
     * Executes a tool remotely in the sandboxed worker environment.
     */
    public ToolExecutionResponse executeRemoteTool(
        String workerBaseUrl,
        String name,
        @Nullable String entrypoint,
        @Nullable String inlineCode,
        Map<String, Object> arguments,
        int timeoutSeconds
    ) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("name", name);
            if (entrypoint != null) payload.put("entrypoint", entrypoint);
            if (inlineCode != null) payload.put("inline_code", inlineCode);
            payload.put("arguments", arguments);
            payload.put("timeout_seconds", timeoutSeconds);

            String json = objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(workerBaseUrl.replaceAll("/+$", "") + "/v1/tools/execute"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(timeoutSeconds + 5L))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            Map<?, ?> map = objectMapper.readValue(response.body(), Map.class);
            boolean success = Boolean.TRUE.equals(map.get("success"));
            Object out = map.get("output");
            String err = map.get("error") != null ? map.get("error").toString() : null;
            long dur = map.get("durationMs") instanceof Number num ? num.longValue() : 0L;
            return new ToolExecutionResponse(success, out, err, dur);
        } catch (Exception e) {
            return new ToolExecutionResponse(false, null, e.getMessage(), 0L);
        }
    }

    /**
     * Executes strict pytest assertions against candidate tool code in a remote worker sandbox.
     */
    public ToolTestResponse runRemoteTests(
        String workerBaseUrl,
        String toolName,
        String inlineCode,
        String testCode,
        int timeoutSeconds
    ) {
        try {
            Map<String, Object> payload = Map.of(
                "name", toolName,
                "inline_code", inlineCode,
                "test_code", testCode,
                "timeout_seconds", timeoutSeconds
            );
            String json = objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(workerBaseUrl.replaceAll("/+$", "") + "/v1/tools/test"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(timeoutSeconds + 5L))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                Map<?, ?> map = objectMapper.readValue(response.body(), Map.class);
                boolean passed = Boolean.TRUE.equals(map.get("passed"));
                int total = map.get("totalTests") instanceof Number num ? num.intValue() : 0;
                int passedCount = map.get("passedTests") instanceof Number num ? num.intValue() : 0;
                int failedCount = map.get("failedTests") instanceof Number num ? num.intValue() : 0;
                String stdout = map.get("stdout") != null ? map.get("stdout").toString() : "";
                String stderr = map.get("stderr") != null ? map.get("stderr").toString() : "";
                String traceback = map.get("traceback") != null ? map.get("traceback").toString() : "";
                long dur = map.get("durationMs") instanceof Number num ? num.longValue() : 0L;
                return new ToolTestResponse(passed, total, passedCount, failedCount, stdout, stderr, traceback, dur);
            }
            return new ToolTestResponse(false, 0, 0, 1, "", "HTTP " + response.statusCode(), "Remote worker returned status " + response.statusCode(), 0L);
        } catch (Exception e) {
            return new ToolTestResponse(false, 0, 0, 1, "", e.getMessage(), e.getClass().getSimpleName() + ": " + e.getMessage(), 0L);
        }
    }
}

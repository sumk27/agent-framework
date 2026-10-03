package com.agentplatform.orchestration;

import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteWorkerClientTest {

    private static HttpServer mockWorkerServer;
    private static String workerBaseUrl;
    private static RemoteWorkerClient client;

    @BeforeAll
    static void startMockWorker() throws Exception {
        mockWorkerServer = HttpServer.create(new InetSocketAddress(0), 0);

        // /health
        mockWorkerServer.createContext("/health", exchange -> {
            String resp = "{\"status\":\"UP\",\"worker\":\"agent-worker\"}";
            exchange.sendResponseHeaders(200, resp.getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp.getBytes());
            }
        });

        // /v1/tools/health
        mockWorkerServer.createContext("/v1/tools/health", exchange -> {
            String resp = "{\"name\":\"calc_tax\",\"type\":\"LOCAL_TOOL\",\"healthy\":true,\"statusCode\":200,\"details\":\"OK\"}";
            exchange.sendResponseHeaders(200, resp.getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp.getBytes());
            }
        });

        // /v1/mcp/health
        mockWorkerServer.createContext("/v1/mcp/health", exchange -> {
            String resp = "{\"name\":\"search-mcp\",\"healthy\":true,\"statusCode\":200,\"details\":\"Connected\"}";
            exchange.sendResponseHeaders(200, resp.getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp.getBytes());
            }
        });

        // /v1/tools/execute
        mockWorkerServer.createContext("/v1/tools/execute", exchange -> {
            String resp = "{\"success\":true,\"output\":84,\"error\":null,\"durationMs\":12}";
            exchange.sendResponseHeaders(200, resp.getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp.getBytes());
            }
        });

        mockWorkerServer.start();
        int port = mockWorkerServer.getAddress().getPort();
        workerBaseUrl = "http://localhost:" + port;
        client = new RemoteWorkerClient();
    }

    @AfterAll
    static void stopMockWorker() {
        if (mockWorkerServer != null) {
            mockWorkerServer.stop(0);
        }
    }

    @Test
    @DisplayName("RemoteWorkerClient: Probes worker node liveness successfully")
    void testWorkerLiveness() {
        assertThat(client.checkWorkerLiveness(workerBaseUrl)).isTrue();
        assertThat(client.checkWorkerLiveness("http://localhost:59999")).isFalse();
    }

    @Test
    @DisplayName("RemoteWorkerClient: Dispatches tool health check to remote worker")
    void testCheckToolHealth() {
        var res = client.checkToolHealth(workerBaseUrl, "calc_tax", "tools/tax.py:health");
        assertThat(res.healthy()).isTrue();
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.details()).contains("OK");
    }

    @Test
    @DisplayName("RemoteWorkerClient: Dispatches MCP health check to remote worker")
    void testCheckMcpHealth() {
        var res = client.checkMcpHealth(workerBaseUrl, "search-mcp", "http", "https://search.internal", null, "/health", "token");
        assertThat(res.healthy()).isTrue();
        assertThat(res.statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("RemoteWorkerClient: Executes tool on remote worker node")
    void testExecuteRemoteTool() {
        var res = client.executeRemoteTool(workerBaseUrl, "calc_tax", "tools/tax.py:run", null, Map.of("x", 42), 5);
        assertThat(res.success()).isTrue();
        assertThat(res.output()).isEqualTo(84);
        assertThat(res.durationMs()).isEqualTo(12L);
    }
}

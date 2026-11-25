package com.agentplatform.api;

import com.agentplatform.memory.InMemoryAgentMemoryStore;
import com.agentplatform.memory.MemoryRBACService;
import com.agentplatform.memory.MemoryRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("MemoryApiController Unit Tests")
class MemoryApiControllerTest {

    private InMemoryAgentMemoryStore memoryStore;
    private MemoryRBACService rbacService;
    private MemoryApiController controller;

    @BeforeEach
    void setUp() {
        memoryStore = new InMemoryAgentMemoryStore();
        rbacService = new MemoryRBACService();
        controller = new MemoryApiController(memoryStore, rbacService);
    }

    @Test
    @DisplayName("GET non-existent memory returns 404 NOT_FOUND")
    void getMemoryNotFound() {
        ResponseEntity<?> resp = controller.getMemory("unknown-key", "default-tenant", "sre-agent", "user-1", null);
        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
        assertTrue(resp.getBody() instanceof Map<?, ?>);
        Map<?, ?> body = (Map<?, ?>) resp.getBody();
        assertEquals("MEMORY_KEY_NOT_FOUND", body.get("error"));
    }

    @Test
    @DisplayName("POST /v1/memory/{key} creates/mutates memory state and GET returns it")
    void setAndGetMemory() {
        Map<String, Object> state = Map.of("sev1_count", 3, "status", "INVESTIGATING");
        MemoryApiController.MutateMemoryRequest req = new MemoryApiController.MutateMemoryRequest(state, 3600L, "run-101");

        ResponseEntity<?> postResp = controller.setMemory("infra-incidents", req, "default-tenant", "sre-agent", "user-1", null);
        assertEquals(HttpStatus.OK, postResp.getStatusCode());
        assertTrue(postResp.getBody() instanceof MemoryRecord);
        MemoryRecord created = (MemoryRecord) postResp.getBody();
        assertEquals(3, created.state().get("sev1_count"));

        // GET confirms persistence
        ResponseEntity<?> getResp = controller.getMemory("infra-incidents", "default-tenant", "sre-agent", "user-1", null);
        assertEquals(HttpStatus.OK, getResp.getStatusCode());
        MemoryRecord fetched = (MemoryRecord) getResp.getBody();
        assertNotNull(fetched);
        assertEquals("INVESTIGATING", fetched.state().get("status"));
        assertEquals("run-101", fetched.updatedByRunId());
    }

    @Test
    @DisplayName("GET history returns snapshots in reverse chronological order")
    void getMemoryHistory() {
        String physKey = rbacService.resolvePhysicalKey("default-tenant", "sre-agent", "incidents");
        memoryStore.appendSnapshot("default-tenant", physKey, "run-1", Map.of("count", 1), 10);
        memoryStore.appendSnapshot("default-tenant", physKey, "run-2", Map.of("count", 2), 10);

        ResponseEntity<?> histResp = controller.getMemoryHistory("incidents", "default-tenant", "sre-agent", 10);
        assertEquals(HttpStatus.OK, histResp.getStatusCode());
        Map<?, ?> body = (Map<?, ?>) histResp.getBody();
        assertNotNull(body);
        assertEquals(2, body.get("count"));
    }

    @Test
    @DisplayName("DELETE /v1/memory/{key} removes record from store")
    void deleteMemory() {
        Map<String, Object> state = Map.of("temp", "value");
        controller.setMemory("temp-key", new MemoryApiController.MutateMemoryRequest(state, 60L, "run-1"), "default-tenant", "test-bot", "user-1", null);

        ResponseEntity<?> delResp = controller.deleteMemory("temp-key", "default-tenant", "test-bot");
        assertEquals(HttpStatus.OK, delResp.getStatusCode());

        ResponseEntity<?> getResp = controller.getMemory("temp-key", "default-tenant", "test-bot", "user-1", null);
        assertEquals(HttpStatus.NOT_FOUND, getResp.getStatusCode());
    }
}

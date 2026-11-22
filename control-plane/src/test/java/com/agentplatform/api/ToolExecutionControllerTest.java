package com.agentplatform.api;

import com.agentplatform.builder.CodeBuilderService;
import com.agentplatform.catalog.ToolCatalogService;
import com.agentplatform.ephemeral.InMemoryEphemeralStateStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.repository.AgentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class ToolExecutionControllerTest {

    private AgentRepository agentRepo;
    private GitOpsSyncService gitopsService;
    private HookExecutionEngine hookEngine;
    private CodeBuilderService codeBuilderService;
    private ToolCatalogService catalogService;
    private InMemoryEphemeralStateStore stateStore;
    private ToolExecutionController controller;

    @BeforeEach
    void setUp() {
        agentRepo = Mockito.mock(AgentRepository.class);
        gitopsService = Mockito.mock(GitOpsSyncService.class);
        hookEngine = new HookExecutionEngine();
        codeBuilderService = Mockito.mock(CodeBuilderService.class);
        catalogService = new ToolCatalogService();
        stateStore = new InMemoryEphemeralStateStore();

        controller = new ToolExecutionController(
            agentRepo,
            gitopsService,
            hookEngine,
            codeBuilderService,
            catalogService,
            stateStore
        );

        when(gitopsService.getProdHead(anyString())).thenReturn(Optional.empty());
        when(gitopsService.getDevBranch(anyString(), anyString())).thenReturn(Optional.empty());
        when(agentRepo.getSpec(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("Imports OpenAPI spec via REST API and executes synthesized HTTP tools with approval gates")
    void testOpenApiImportAndToolExecutionGates() throws Exception {
        Path specPath = Path.of("../catalog/openapi/stripe-payment.yaml");
        if (!Files.exists(specPath)) {
            specPath = Path.of("catalog/openapi/stripe-payment.yaml");
        }
        String yamlContent = Files.readString(specPath);

        // 1. POST /v1/tools/openapi/import
        ToolExecutionController.ImportOpenApiRequest importReq = new ToolExecutionController.ImportOpenApiRequest(
            "stripe",
            yamlContent,
            "https://api.stripe.com",
            "STRIPE_KEY"
        );

        ResponseEntity<?> importResp = controller.importOpenApi("default-tenant", importReq);
        assertThat(importResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 2. Execute get_charge (safe read -> executed without approval)
        ToolExecutionController.ExecuteToolRequest getReq = new ToolExecutionController.ExecuteToolRequest(
            "get_charge",
            Map.of("charge_id", "ch_test_999"),
            "run-123",
            "user-1",
            null
        );

        ResponseEntity<ToolExecutionController.ExecuteToolResponse> getResp = controller.executeToolWithHooks("test-agent", getReq);
        assertThat(getResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResp.getBody()).isNotNull();
        assertThat(getResp.getBody().status()).isEqualTo("EXECUTED");
        assertThat(String.valueOf(getResp.getBody().output()))
            .contains("HTTP GET to https://api.stripe.com/v1/charges/ch_test_999 completed successfully with status 200");

        // 3. Execute create_refund (sensitive write -> intercepted by smart HITL approval gate)
        ToolExecutionController.ExecuteToolRequest refundReq = new ToolExecutionController.ExecuteToolRequest(
            "create_refund",
            Map.of("charge", "ch_test_999", "amount", 5000),
            "run-124",
            "user-1",
            null
        );

        ResponseEntity<ToolExecutionController.ExecuteToolResponse> refundResp = controller.executeToolWithHooks("test-agent", refundReq);
        assertThat(refundResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(refundResp.getBody()).isNotNull();
        assertThat(refundResp.getBody().status()).isEqualTo("WAITING_APPROVAL");
        assertThat(refundResp.getBody().reason()).contains("create_refund");
    }

    @Test
    @DisplayName("Returns 400 when OpenAPI spec content is invalid")
    void testInvalidOpenApiImport() {
        ToolExecutionController.ImportOpenApiRequest invalidReq = new ToolExecutionController.ImportOpenApiRequest(
            "bad-api",
            "::not valid yaml or json::",
            null,
            null
        );

        ResponseEntity<?> resp = controller.importOpenApi("default-tenant", invalidReq);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Virtualizes large tool execution outputs with scratch spilling and serves paged slices")
    void testToolOutputVirtualizationAndScratchSliceEndpoint() {
        // Build 200 lines of output (>4096 chars)
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            sb.append("System dump line ").append(i).append(": process memory heap allocated ").append(i * 1024).append(" bytes\n");
        }
        String largeOutput = sb.toString();

        ToolExecutionController.ExecuteToolRequest req = new ToolExecutionController.ExecuteToolRequest(
            "dump_memory",
            Map.of("mockOutput", largeOutput),
            "run-large-101",
            "user-admin",
            null
        );

        ResponseEntity<ToolExecutionController.ExecuteToolResponse> resp = controller.executeToolWithHooks("test-agent", req);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().truncated()).isTrue();
        assertThat(resp.getBody().scratchRef()).isNotNull();
        assertThat(resp.getBody().scratchRef()).startsWith("scratch://runs/run-large-101/tools/dump_memory/");
        assertThat(String.valueOf(resp.getBody().output())).contains("TOOL OUTPUT TRUNCATED");

        // Verify GET /v1/tools/scratch
        String scratchRef = resp.getBody().scratchRef();
        assertThat(scratchRef).isNotNull();
        ResponseEntity<?> sliceResp = controller.readScratchSlice(scratchRef, 50, 2);
        assertThat(sliceResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sliceResp.getBody()).isInstanceOf(Map.class);
        if (sliceResp.getBody() instanceof Map<?, ?> bodyMap) {
            assertThat(bodyMap.get("scratchRef")).isEqualTo(scratchRef);
            assertThat(String.valueOf(bodyMap.get("content"))).contains("System dump line 50:");
            assertThat(String.valueOf(bodyMap.get("content"))).contains("System dump line 51:");
            assertThat(String.valueOf(bodyMap.get("content"))).doesNotContain("System dump line 52:");
        }

        // Verify executing read_scratch as a tool directly
        ToolExecutionController.ExecuteToolRequest readReq = new ToolExecutionController.ExecuteToolRequest(
            "read_scratch",
            Map.of("scratch_ref", scratchRef, "offset", 10, "limit", 2),
            "run-large-101",
            "user-admin",
            null
        );
        ResponseEntity<ToolExecutionController.ExecuteToolResponse> readResp = controller.executeToolWithHooks("test-agent", readReq);
        assertThat(readResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readResp.getBody()).isNotNull();
        assertThat(String.valueOf(readResp.getBody().output())).contains("System dump line 10:");
        assertThat(String.valueOf(readResp.getBody().output())).contains("System dump line 11:");
        assertThat(String.valueOf(readResp.getBody().output())).doesNotContain("System dump line 12:");
    }
}

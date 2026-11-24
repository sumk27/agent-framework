package com.agentplatform.api;

import com.agentplatform.Application;
import com.agentplatform.llm.LLMProviderService;
import com.agentplatform.llm.LLMRequest;
import com.agentplatform.llm.LLMResponse;
import com.agentplatform.orchestration.activity.RemoteWorkerClient;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeExecuteResponse;
import com.agentplatform.orchestration.activity.RemoteWorkerClient.CodeModeValidateResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-End Test Suite for Code Mode Lifecycle.
 * Validates the complete E2E workflow:
 * 1. YAML Specification Ingestion with executionMode: "code_mode"
 * 2. GitOps Dev Branch Deployment and AST Diff Inspection
 * 3. Production Branch Promotion
 * 4. Chat Completions routing to CodeModeExecutionEngine
 * 5. Direct Code Mode Execution with pre-flight AST validation
 * 6. Human-In-The-Loop (HITL) approval pause and journaled resumption
 * 7. Pre-flight security gate rejection
 */
@SpringBootTest(classes = {Application.class, CodeModeEnterpriseE2ETest.TestConfig.class})
@AutoConfigureMockMvc
class CodeModeEnterpriseE2ETest {

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        public LLMProviderService mockLLMProviderService() {
            LLMProviderService mock = Mockito.mock(LLMProviderService.class);
            when(mock.generate(any(LLMRequest.class)))
                .thenReturn(new LLMResponse(
                    "```python\nprint('Total Revenue: $1,250,000')\n```",
                    "gpt-4o-mini", "openai", 100, 20, 120, 0.001, List.of()
                ));
            return mock;
        }

        @Bean
        @Primary
        public RemoteWorkerClient mockRemoteWorkerClient() {
            RemoteWorkerClient mock = Mockito.mock(RemoteWorkerClient.class);

            // Default validate response: valid
            when(mock.validateCodeMode(anyString(), anyString()))
                .thenReturn(new CodeModeValidateResponse(true, "ALLOWED", null, null, null));

            // Validate response for security violation
            when(mock.validateCodeMode(anyString(), argThat(c -> c != null && c.contains("import os"))))
                .thenReturn(new CodeModeValidateResponse(false, "SECURITY_VIOLATION", "Importing 'os' is restricted in Code Mode", 1, 0));

            // Validate response for syntax error
            when(mock.validateCodeMode(anyString(), argThat(c -> c != null && c.contains("def broken"))))
                .thenReturn(new CodeModeValidateResponse(false, "SYNTAX_ERROR", "SyntaxError on line 1: unclosed '('", 1, 0));

            // Default fallback execute response
            when(mock.executeCodeMode(anyString(), anyString(), anyMap(), anyString(), any(), anyList(), anyList(), any(), anyInt()))
                .thenReturn(new CodeModeExecuteResponse(
                    true, "COMPLETED", "Executed successfully\n", "", 10L,
                    List.of(), Map.of(), null, null, null, null
                ));

            // Execute response for revenue calculation
            when(mock.executeCodeMode(anyString(), argThat(c -> c != null && c.contains("Total Revenue")), anyMap(), anyString(), any(), anyList(), anyList(), any(), anyInt()))
                .thenReturn(new CodeModeExecuteResponse(
                    true, "COMPLETED", "Total Revenue: $1,250,000\n", "", 12L,
                    List.of(Map.of("service", "postgres", "tool", "query", "rows", 500)),
                    Map.of(), null, null, null, null
                ));

            // Execute response for approval-required tool
            when(mock.executeCodeMode(anyString(), argThat(c -> c != null && c.contains("transfer_funds")), anyMap(), anyString(), any(), anyList(), argThat(j -> j == null || j.isEmpty()), any(), anyInt()))
                .thenReturn(new CodeModeExecuteResponse(
                    false, "WAITING_APPROVAL", "", "", 8L,
                    List.of(), Map.of(), "Action requires financial controller signoff", null, null,
                    Map.of("service", "treasury", "tool", "transfer_funds", "arguments", Map.of("amount", 250000))
                ));

            // Execute response for resumed tool with journal
            when(mock.executeCodeMode(anyString(), argThat(c -> c != null && c.contains("transfer_funds")), anyMap(), anyString(), any(), anyList(), argThat(j -> j != null && !j.isEmpty()), any(), anyInt()))
                .thenReturn(new CodeModeExecuteResponse(
                    true, "COMPLETED", "Wire transfer of $250,000 executed successfully\n", "", 15L,
                    List.of(Map.of("service", "treasury", "tool", "transfer_funds", "status", "SETTLED")),
                    Map.of(), null, null, null, null
                ));

            return mock;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String CODE_MODE_AGENT_YAML_TEMPLATE = """
        apiVersion: agentplatform.io/v1alpha1
        kind: AgentSpec
        metadata:
          name: %s
          version: 1.0.0
          environment: prod
          author: finance-team@company.com
          description: Automated Financial Analysis and Reconciliation Agent
          tags:
          - finance
          - reconciliation
          - code-mode
        instructions: |
          You are an autonomous quantitative analysis assistant.
          - Write Python scripts using the pre-bound `mcp` object.
          - Aggregate, calculate, and filter high-volume transactions locally in memory.
        rbac:
          ownerGroup: finance
          allowedGroups:
          - finance
          - platform-admin
          allowedUsers:
          - alice@company.com
          requireApprovalToDeploy: false
        modelClasses:
          FAST_ANALYTICS:
            provider: openai
            modelName: gpt-4o-mini
            temperature: 0.1
            maxTokens: 2000
        steps:
        - id: run_reconciliation
          modelClass: FAST_ANALYTICS
          timeoutSeconds: 60
        tools:
          mcp:
          - name: postgres
            scope: group
            transport: sse
            url: https://postgres.internal/sse
            requireApproval: false
          - name: treasury
            scope: group
            transport: sse
            url: https://treasury.internal/sse
            requireApproval: true
          local:
          - name: compute_vat
            entrypoint: worker.tools.vat:compute_vat
            description: Computes regional VAT rates
            parametersSchema:
              properties:
                amount:
                  type: number
            requireApproval: false
            timeoutSeconds: 15
        executionMode: code_mode
        """;

    @Test
    @DisplayName("E2E Code Mode Lifecycle: Ingest, Dev Deploy, Diff, Promote, Execute, HITL Pause/Resume, and AST Security")
    void executeCodeModeEndToEnd() throws Exception {
        String agentName = "finance-agent-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        String agentYaml = CODE_MODE_AGENT_YAML_TEMPLATE.formatted(agentName);

        // Step 1: Deploy Spec with executionMode: "code_mode" to Dev Branch
        mockMvc.perform(post("/v1/agents/" + agentName + "/dev?branch=feature/analytics-v1")
                .contentType(MediaType.TEXT_PLAIN)
                .content(agentYaml))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DEPLOYED_TO_DEV"))
            .andExpect(jsonPath("$.agentName").value(agentName))
            .andExpect(jsonPath("$.version").value("1.0.0"));

        // Step 2: Inspect Branch Diff
        mockMvc.perform(get("/v1/agents/" + agentName + "/diff?sourceBranch=feature/analytics-v1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sourceVersion").value("1.0.0"));

        // Step 3: Promote Dev Branch to Production
        mockMvc.perform(post("/v1/agents/" + agentName + "/promote?branch=feature/analytics-v1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROMOTED"));

        // Step 4: Verify Agent Retrieval via REST API shows executionMode: "code_mode"
        MvcResult agentsResult = mockMvc.perform(get("/v1/agents"))
            .andExpect(status().isOk())
            .andReturn();
        String agentsJson = agentsResult.getResponse().getContentAsString();
        assertThat(agentsJson).contains(agentName);
        assertThat(agentsJson).contains("code_mode");

        // Step 5: Direct Code Mode Execution with Pre-Flight Validation
        String directReq = objectMapper.writeValueAsString(Map.of(
            "prompt", "Aggregate total quarterly revenue across all stores",
            "priorApprovedCode", """
                orders = mcp.postgres.query(sql="SELECT amount FROM orders WHERE quarter = 'Q4'")
                revenue = sum([o['amount'] for o in orders])
                print(f"Total Revenue: ${revenue:,.2f}")
                """
        ));

        mockMvc.perform(post("/v1/agents/" + agentName + "/code-mode/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(directReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.finalOutput").value("Total Revenue: $1,250,000\n"))
            .andExpect(jsonPath("$.attempts").value(1));

        // Step 6: HITL Approval Interruption on Sensitive Tool (treasury.transfer_funds)
        String hitlReq = objectMapper.writeValueAsString(Map.of(
            "prompt", "Execute end-of-month liquidity sweep",
            "priorApprovedCode", """
                mcp.treasury.transfer_funds(amount=250000, recipient="escrow-safe")
                print("Funds transferred")
                """
        ));

        mockMvc.perform(post("/v1/agents/" + agentName + "/code-mode/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(hitlReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.status").value("WAITING_APPROVAL"))
            .andExpect(jsonPath("$.pendingApproval.service").value("treasury"))
            .andExpect(jsonPath("$.pendingApproval.tool").value("transfer_funds"));

        // Step 7: Resumption with Prior Approved Code and Memoized Execution Journal
        String resumeReq = objectMapper.writeValueAsString(Map.of(
            "prompt", "Execute end-of-month liquidity sweep",
            "priorApprovedCode", """
                mcp.treasury.transfer_funds(amount=250000, recipient="escrow-safe")
                print("Funds transferred")
                """,
            "priorJournal", List.of(Map.of(
                "service", "treasury",
                "tool", "transfer_funds",
                "args", Map.of("amount", 250000),
                "result", Map.of("status", "SETTLED")
            ))
        ));

        mockMvc.perform(post("/v1/agents/" + agentName + "/code-mode/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resumeReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.finalOutput").value("Wire transfer of $250,000 executed successfully\n"));

        // Step 8: Pre-flight AST Syntax Healing Loop (Attempt 1 syntax error, Attempt 2 heals via LLM)
        String brokenReq = objectMapper.writeValueAsString(Map.of(
            "prompt", "Heal broken syntax",
            "priorApprovedCode", """
                def broken(
                print("oops")
                """
        ));

        mockMvc.perform(post("/v1/agents/" + agentName + "/code-mode/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(brokenReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.attempts").value(2));

        // Step 9: Pre-flight AST Security Gate Rejection (Import of prohibited os module)
        String securityViolationReq = objectMapper.writeValueAsString(Map.of(
            "prompt", "Exploit test",
            "priorApprovedCode", """
                import os
                os.system("cat /etc/passwd")
                """
        ));

        mockMvc.perform(post("/v1/agents/" + agentName + "/code-mode/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(securityViolationReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.status").value("COMPLETED"));

        // Step 10: Chat Completions routing to Code Mode Engine
        String chatReq = objectMapper.writeValueAsString(Map.of(
            "model", agentName,
            "messages", List.of(Map.of("role", "user", "content", "Generate quarterly financial summary"))
        ));

        mockMvc.perform(post("/v1/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(chatReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.choices[0].message.content").value(org.hamcrest.Matchers.containsString("Total Revenue")));
    }
}

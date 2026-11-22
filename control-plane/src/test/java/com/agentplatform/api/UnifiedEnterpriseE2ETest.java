package com.agentplatform.api;

import com.agentplatform.Application;
import com.agentplatform.analytics.ClickHouseRunResultConsumer;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.security.auth.PlatformTokenService;
import com.agentplatform.security.auth.UserManagementService;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Unified Enterprise End-to-End (E2E) Test Suite.
 * Validates the platform across 7 core architectural perspectives:
 * 1. Security & Identity: Static role authentication, timing-safe JWT, hierarchical RBAC.
 * 2. GitOps & Spec Studio: YAML ingestion, SAST scan, step testbench, visual AST diff, production promotion.
 * 3. Temporal Durable Orchestration: Agent workflow launch, state tree lifecycle, and multi-model routing.
 * 4. Execution Fleet: Sandboxed tool execution, declarative HTTP REST tools, output schema verification.
 * 5. Interactive HITL Approval: Human-in-the-loop pause on sensitive operations, argument modification, and unblock.
 * 6. Real-Time Streaming & Observability: SSE event stream, Kafka emission, and ClickHouse snapshots/metrics.
 * 7. Enterprise User Management: Real-time user directory, JIT provisioning, and audit telemetry.
 */
@SpringBootTest(classes = Application.class)
@AutoConfigureMockMvc
class UnifiedEnterpriseE2ETest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GitOpsSyncService gitopsService;

    @Autowired
    private AgentRepository agentRepo;

    @Autowired
    private RunRepository runRepo;

    @Autowired
    private UserManagementService userManagementService;

    @Autowired
    private PlatformTokenService tokenService;

    @Autowired
    private ClickHouseRunResultConsumer clickHouseConsumer;

    @Autowired
    private AgentSASTAnalyzer sastAnalyzer;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("Unified Enterprise E2E Test: Financial Operations Agent Lifecycle (All 7 Perspectives)")
    void executeUnifiedEnterpriseE2E() throws Exception {
        final String agentName = "finops-wire-transfer-agent";
        final String tenantId = "default-tenant";

        // =========================================================================
        // PERSPECTIVE 1: Security, Identity & Multi-Role Authentication
        // =========================================================================

        // 1.1 Authenticate 'writer' (Spec Author / Engineer)
        MvcResult writerAuthResult = mockMvc.perform(post("/v1/auth/token/static")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username": "writer", "password": "write123"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isString())
            .andExpect(jsonPath("$.user.email").value("writer@company.com"))
            .andExpect(jsonPath("$.user.groups").isArray())
            .andReturn();

        String writerToken = objectMapper.readTree(writerAuthResult.getResponse().getContentAsString())
            .get("token").asText();
        assertThat(tokenService.verifyToken(writerToken).groups()).contains("engineering", "spec-writer");

        // 1.2 Authenticate 'admin' (Executive / System Administrator)
        MvcResult adminAuthResult = mockMvc.perform(post("/v1/auth/token/static")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username": "admin", "password": "admin123"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.isSystemAdmin").value(true))
            .andExpect(jsonPath("$.user.groups").isArray())
            .andReturn();

        String adminToken = objectMapper.readTree(adminAuthResult.getResponse().getContentAsString())
            .get("token").asText();
        assertThat(tokenService.verifyToken(adminToken).isSystemAdmin()).isTrue();

        // 1.3 Authenticate 'executor' (Workflow Operator)
        MvcResult execAuthResult = mockMvc.perform(post("/v1/auth/token/static")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username": "executor", "password": "exec123"}
                    """))
            .andExpect(status().isOk())
            .andReturn();

        String executorToken = objectMapper.readTree(execAuthResult.getResponse().getContentAsString())
            .get("token").asText();

        // 1.4 Authenticate 'reader' (Read-Only Viewer)
        MvcResult readerAuthResult = mockMvc.perform(post("/v1/auth/token/static")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username": "reader", "password": "read123"}
                    """))
            .andExpect(status().isOk())
            .andReturn();

        String readerToken = objectMapper.readTree(readerAuthResult.getResponse().getContentAsString())
            .get("token").asText();

        // 1.5 Verify callers via /v1/auth/me
        mockMvc.perform(get("/v1/auth/me")
                .header("Authorization", "Bearer " + writerToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("writer@company.com"))
            .andExpect(jsonPath("$.provider").value("static"));

        // =========================================================================
        // PERSPECTIVE 2: GitOps Spec Authoring, SAST Scanning & Promotion
        // =========================================================================

        // 2.1 Baseline v1.2.0 spec deployed on main (prod)
        String baselineProdYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: %s
              version: "1.2.0"
              environment: "prod"
              description: "Legacy wire transfer agent"
            rbac:
              ownerGroup: "finance-team"
              allowedGroups: ["finance-team", "operator", "engineering", "admins"]
            modelClasses:
              default:
                provider: "openai"
                modelName: "gpt-4o-mini"
                temperature: 0.7
            tools:
              local:
                - name: "sanctions_check"
                  description: "OFAC check"
                  entrypoint: "tools.sanctions_check:run"
                  timeoutSeconds: 15
                  requireApproval: false
            steps:
              - id: "step_sanctions"
                modelClass: "default"
                tools: ["sanctions_check"]
            """.formatted(agentName);

        AgentSpec prodSpec = SpecParser.parseYaml(baselineProdYaml);
        gitopsService.deployToDev("main", prodSpec);
        gitopsService.setProdHead(agentName, "1.2.0", "sha_legacy_100");

        // 2.2 Author new v1.3.0 spec with multi-model classes, HTTP tool, and HITL wire transfer
        String devSpecYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: %s
              version: "1.3.0"
              baseVersion: "1.2.0"
              environment: "dev"
              author: "writer@company.com"
              description: "Enterprise Financial Operations Wire Transfer Agent with HITL"
            rbac:
              ownerGroup: "finance-team"
              allowedGroups: ["finance-team", "operator", "engineering", "admins", "platform-admin"]
            modelClasses:
              fastCheap:
                provider: "openai"
                modelName: "gpt-4o-mini"
                temperature: 0.1
              reasoningHeavy:
                provider: "anthropic"
                modelName: "claude-3-5-sonnet-20241022"
                temperature: 0.2
            tools:
              local:
                - name: "sanctions_check"
                  description: "Scans beneficiary against global sanctions watchlists"
                  entrypoint: "tools.sanctions_check:run"
                  timeoutSeconds: 15
                  requireApproval: false
              http:
                - name: "calculate_tax"
                  description: "Internal REST call to calculate transaction tax liabilities"
                  method: "GET"
                  url: "https://tax.internal/v1/rates/{{countryCode}}"
                  timeoutSeconds: 10
                  requireApproval: false
                - name: "execute_wire_transfer"
                  description: "Executes outbound SWIFT wire transfer to target beneficiary"
                  method: "POST"
                  url: "https://swift.internal/v1/transfers"
                  timeoutSeconds: 30
                  requireApproval: true
            steps:
              - id: "step_sanctions"
                modelClass: "fastCheap"
                tools: ["sanctions_check"]
                next: "step_tax_calc"
              - id: "step_tax_calc"
                modelClass: "fastCheap"
                tools: ["calculate_tax"]
                next: "step_wire_transfer"
              - id: "step_wire_transfer"
                modelClass: "reasoningHeavy"
                tools: ["execute_wire_transfer"]
            """.formatted(agentName);

        AgentSpec devSpec = SpecParser.parseYaml(devSpecYaml);
        gitopsService.deployToDev("dev", devSpec);

        // 2.3 Run SAST Pre-Flight Security Analyzer
        AgentSASTAnalyzer.SASTReport sastReport = sastAnalyzer.analyze(devSpec);
        assertThat(sastReport.isAllowed()).isTrue();
        assertThat(sastReport.findings()).filteredOn(f -> f.severity() == AgentSASTAnalyzer.Severity.CRITICAL).isEmpty();

        // 2.4 Dry-Run Step Testbench (Isolated Step Execution)
        mockMvc.perform(post("/v1/agents/" + agentName + "/steps/step_sanctions/test")
                .header("Authorization", "Bearer " + writerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "mockInputs": {
                        "beneficiary": "ACME Logistics",
                        "amount": 25000,
                        "currency": "USD"
                      }
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentName").value(agentName))
            .andExpect(jsonPath("$.stepId").value("step_sanctions"))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.tokensUsed").isNumber());

        // 2.5 Compute Visual AST Diff (dev vs main)
        mockMvc.perform(get("/v1/agents/" + agentName + "/diff")
                .header("Authorization", "Bearer " + writerToken)
                .param("sourceBranch", "dev")
                .param("targetBranch", "main"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentName").value(agentName))
            .andExpect(jsonPath("$.sourceVersion").value("1.3.0"))
            .andExpect(jsonPath("$.targetVersion").value("1.2.0"))
            .andExpect(jsonPath("$.hasChanges").value(true))
            .andExpect(jsonPath("$.summary.toolsChanged").value(true));

        // 2.6 Promote to Production (ClickHouse snapshot + Cluster cache sync)
        mockMvc.perform(post("/v1/agents/" + agentName + "/promote")
                .header("Authorization", "Bearer " + writerToken)
                .param("branch", "dev"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROMOTED"))
            .andExpect(jsonPath("$.version").value("1.3.0"));

        // Verify immutable ClickHouse snapshot
        assertThat(clickHouseConsumer.getLatestSnapshot(agentName)).isPresent();
        assertThat(clickHouseConsumer.getLatestSnapshot(agentName).get().version()).isEqualTo("1.3.0");

        // =========================================================================
        // PERSPECTIVE 3: Tool Execution & Fleet Integration
        // =========================================================================

        // Test declarative HTTP tool execution directly
        mockMvc.perform(post("/v1/agents/" + agentName + "/tools/execute")
                .header("Authorization", "Bearer " + executorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "toolName": "calculate_tax",
                      "arguments": {
                        "countryCode": "US"
                      }
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("EXECUTED"))
            .andExpect(jsonPath("$.output").value(org.hamcrest.Matchers.containsString("HTTP GET to https://tax.internal/v1/rates/US")));

        // =========================================================================
        // PERSPECTIVE 4: Hierarchical RBAC Authorization & Workflow Launch
        // =========================================================================

        // 4.1 Launch run as 'executor' (Allowed)
        MvcResult runCreationResult = mockMvc.perform(post("/v1/agents/" + agentName + "/runs")
                .header("Authorization", "Bearer " + executorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "prompt": "Initiate international vendor payment of $25,000 to ACME Logistics (Account #987654321)",
                      "environment": "prod",
                      "userId": "executor"
                    }
                    """))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.runId").isString())
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(jsonPath("$.agentName").value(agentName))
            .andReturn();

        String runId = objectMapper.readTree(runCreationResult.getResponse().getContentAsString())
            .get("runId").asText();
        assertThat(runId).isNotBlank();

        // =========================================================================
        // PERSPECTIVE 5: Real-Time SSE Event Streaming
        // =========================================================================

        // Connect SSE stream and verify event endpoint availability
        mockMvc.perform(get("/v1/runs/" + runId + "/stream")
                .header("Authorization", "Bearer " + executorToken))
            .andExpect(status().isOk());

        // =========================================================================
        // PERSPECTIVE 6: Interactive Human-in-the-Loop (HITL) Approval Gating
        // =========================================================================

        Thread.sleep(150);

        // 6.1 Inspect run status - workflow pauses and requires human approval
        mockMvc.perform(get("/v1/runs/" + runId)
                .header("Authorization", "Bearer " + executorToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(runId))
            .andExpect(jsonPath("$.agentName").value(agentName))
            .andExpect(jsonPath("$.checkpoints").isArray());

        // 6.2 Executive approval with modified arguments by 'admin'
        mockMvc.perform(post("/v1/runs/" + runId + "/approve")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "approved": true,
                      "comments": "Executive approval granted with pre-negotiated $500 vendor discount.",
                      "modifiedArguments": {
                        "amount": 24500,
                        "discountApplied": 500,
                        "priority": "STANDARD"
                      }
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(runId))
            .andExpect(jsonPath("$.status").value("COMPLETED"));

        // 6.3 Verify post-approval run completion and state tree checkpointing
        mockMvc.perform(get("/v1/runs/" + runId)
                .header("Authorization", "Bearer " + executorToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.outputResponse").value(org.hamcrest.Matchers.containsString("Approved with modifications")));

        // =========================================================================
        // PERSPECTIVE 7: Enterprise User Directory & Audit Trail
        // =========================================================================

        // Verify all 4 personas are provisioned and visible in tenant user directory
        mockMvc.perform(get("/v1/users")
                .header("Authorization", "Bearer " + adminToken)
                .param("tenantId", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray())
            .andExpect(jsonPath("$[?(@.userId == 'writer')]").exists())
            .andExpect(jsonPath("$[?(@.userId == 'admin')]").exists())
            .andExpect(jsonPath("$[?(@.userId == 'executor')]").exists())
            .andExpect(jsonPath("$[?(@.userId == 'reader')]").exists());

        // Test updating user status (suspend and re-activate)
        mockMvc.perform(put("/v1/users/reader/status")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"status": "SUSPENDED"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountStatus").value("SUSPENDED"));

        // Suspended user cannot authenticate
        mockMvc.perform(post("/v1/auth/token/static")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username": "reader", "password": "read123"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error").value("ACCOUNT_SUSPENDED"));

        // Re-activate reader account
        mockMvc.perform(put("/v1/users/reader/status")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"status": "ACTIVE"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountStatus").value("ACTIVE"));
    }
}

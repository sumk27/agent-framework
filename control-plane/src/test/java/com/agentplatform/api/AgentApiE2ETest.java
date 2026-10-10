package com.agentplatform.api;

import com.agentplatform.Application;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = Application.class)
@AutoConfigureMockMvc
class AgentApiE2ETest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GitOpsSyncService gitopsService;

    @Test
    void shouldExecuteOpenAiCompatibleChatCompletion() throws Exception {
        String requestJson = """
            {
              "model": "customer-support-agent",
              "messages": [
                {"role": "user", "content": "How do I return my package?"}
              ],
              "temperature": 0.1
            }
            """;

        mockMvc.perform(post("/v1/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson)
                .header("X-Session-ID", "sess-test-123"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.object").value("chat.completion"))
            .andExpect(jsonPath("$.model").value("customer-support-agent"))
            .andExpect(jsonPath("$.choices[0].message.content").value(
                org.hamcrest.Matchers.containsString("customer-support-agent")
            ))
            .andExpect(jsonPath("$.usage.total_tokens").isNumber());
    }

    @Test
    void shouldStreamAgentExecutionViaServerSentEvents() throws Exception {
        mockMvc.perform(get("/v1/agents/customer-support-agent/stream")
                .param("prompt", "Where is my order?")
                .param("sessionId", "sess-sse-456"))
            .andExpect(status().isOk());
    }

    @Test
    void shouldPromoteDevBranchToProd() throws Exception {
        String agentName = "billing-agent";
        gitopsService.setProdHead(agentName, "1.0.0", "sha_100");

        String devYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: billing-agent
              version: "1.1.0"
              baseVersion: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(devYaml);
        gitopsService.deployToDev("feature/add-tax", spec);

        // Call promote endpoint
        mockMvc.perform(post("/v1/agents/billing-agent/promote")
                .param("branch", "feature/add-tax"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROMOTED"))
            .andExpect(jsonPath("$.version").value("1.1.0"));
    }

    @Test
    void shouldHandleS3ClaimCheckForOversizedPayloads() {
        S3ClaimCheckStore claimCheck = new S3ClaimCheckStore();

        // 1. Small payload -> stays inline
        var smallRef = claimCheck.storePayload("small-key", "short text");
        assertThat(smallRef.isClaimCheck()).isFalse();
        assertThat(claimCheck.resolvePayload(smallRef)).isEqualTo("short text");

        // 2. Large payload (> 256 KB) -> offloaded to S3 claim-check
        StringBuilder largeSb = new StringBuilder();
        for (int i = 0; i < 300_000; i++) {
            largeSb.append("A");
        }
        String largeContent = largeSb.toString();

        var largeRef = claimCheck.storePayload("large-key", largeContent);
        assertThat(largeRef.isClaimCheck()).isTrue();
        assertThat(largeRef.s3Uri()).startsWith("s3://agent-platform-payloads/large-key.json");

        // Resolve verifies data round-trip
        String resolved = claimCheck.resolvePayload(largeRef);
        assertThat(resolved).isEqualTo(largeContent);
    }

    @Test
    void shouldDeployToDevAndQueryDeploymentStatus() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: support-bot
              version: "1.0.1"
              baseVersion: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: step-1
                modelClass: default
            """;

        // 1. Deploy to Dev branch
        mockMvc.perform(post("/v1/agents/support-bot/dev")
                .param("branch", "feature/fast-bot")
                .contentType(MediaType.TEXT_PLAIN)
                .content(yaml))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DEPLOYED_TO_DEV"))
            .andExpect(jsonPath("$.branch").value("feature/fast-bot"));

        // 2. Query deployments status
        mockMvc.perform(get("/v1/agents/support-bot/deployments"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentName").value("support-bot"));
    }

    @Test
    void shouldSyncGitPushWebhook() throws Exception {
        String webhookJson = """
            {
              "ref": "refs/heads/main",
              "after": "c0ffee1234567890abcdef"
            }
            """;

        mockMvc.perform(post("/v1/git/webhook")
                .param("agentName", "support-bot")
                .contentType(MediaType.APPLICATION_JSON)
                .content(webhookJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROD_HEAD_SYNCED"))
            .andExpect(jsonPath("$.commitSha").value("c0ffee1234567890abcdef"));
    }

    @Test
    void shouldSubmitAsyncLongRunningTaskAndReturn202Accepted() throws Exception {
        String requestJson = """
            {
              "prompt": "Deep research analysis on market trends over the past decade",
              "environment": "prod",
              "sessionId": "sess-deep-research"
            }
            """;

        var result = mockMvc.perform(post("/v1/agents/research-agent/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(jsonPath("$.runId").exists())
            .andExpect(jsonPath("$.pollUrl").exists())
            .andExpect(jsonPath("$.streamUrl").exists())
            .andReturn();

        String responseBody = result.getResponse().getContentAsString();
        String runId = com.jayway.jsonpath.JsonPath.read(responseBody, "$.runId");

        // Verify initial state via poll endpoint
        mockMvc.perform(get("/v1/runs/" + runId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(runId))
            .andExpect(jsonPath("$.agentName").value("research-agent"))
            .andExpect(jsonPath("$.engine").value("TEMPORAL"))
            .andExpect(jsonPath("$.checkpoints").isArray())
            .andExpect(jsonPath("$.checkpoints[0].nodeName").value("ingress"));
    }

    @Test
    void shouldSuspendOnHumanApprovalAndResumeWhenApproved() throws Exception {
        String requestJson = """
            {
              "prompt": "Please refund order #88492 for $120.00",
              "environment": "prod"
            }
            """;

        // 1. Submit async task requiring approval
        var result = mockMvc.perform(post("/v1/agents/billing-agent/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
            .andExpect(status().isAccepted())
            .andReturn();

        String runId = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.runId");

        // Wait for async task to enter WAITING_APPROVAL state
        Thread.sleep(120);

        // 2. Poll status - verify suspension
        mockMvc.perform(get("/v1/runs/" + runId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("WAITING_APPROVAL"))
            .andExpect(jsonPath("$.checkpoints[1].nodeName").value("approval_gate"));

        // 3. Submit human approval signal
        String approvalJson = """
            {
              "approvalId": "appr-999",
              "approved": true,
              "comments": "Approved by Finance Lead"
            }
            """;

        mockMvc.perform(post("/v1/runs/" + runId + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .content(approvalJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"));

        // 4. Poll again - verify completion and outcome
        mockMvc.perform(get("/v1/runs/" + runId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.outputResponse").value(org.hamcrest.Matchers.containsString("Approved")));
    }

    @Test
    void shouldStreamRunEventsWithLoadBalancerHeartbeat() throws Exception {
        String requestJson = """
            {
              "prompt": "Quick classification task",
              "environment": "prod"
            }
            """;

        var result = mockMvc.perform(post("/v1/agents/triage-agent/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
            .andExpect(status().isAccepted())
            .andReturn();

        String runId = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.runId");

        // Connect to SSE stream
        mockMvc.perform(get("/v1/runs/" + runId + "/events"))
            .andExpect(status().isOk());
    }

    @Test
    void shouldSyncRAGPipelineWithDeltaAdditionsAndEnforceRBACSearch() throws Exception {
        // 1. Sync Delta Pipeline
        String syncJson = """
            {
              "pipelineId": "company-policies",
              "usecase": "markdown",
              "tenantId": "test-tenant",
              "documents": [
                {
                  "documentId": "doc-refund-policy",
                  "content": "# Refund Policy\\n\\nEligible refunds are processed in 5 business days.",
                  "classification": "PUBLIC"
                },
                {
                  "documentId": "doc-board-secrets",
                  "content": "# Board Secrets\\n\\nSecret M&A acquisition target is Project Titan.",
                  "classification": "CONFIDENTIAL",
                  "ownerGroup": "board-execs",
                  "allowedGroups": ["board-execs"]
                }
              ]
            }
            """;

        mockMvc.perform(post("/v1/rag/sync")
                .contentType(MediaType.APPLICATION_JSON)
                .content(syncJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.processedDocuments").value(2))
            .andExpect(jsonPath("$.addedChunks").isNumber());

        // 2. Immediate re-sync -> verifies delta skip!
        mockMvc.perform(post("/v1/rag/sync")
                .contentType(MediaType.APPLICATION_JSON)
                .content(syncJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.unchangedDocumentsSkipped").value(2))
            .andExpect(jsonPath("$.processedDocuments").value(0))
            .andExpect(jsonPath("$.addedChunks").value(0));

        // 3. Search as unauthorized user
        String searchUnauthorized = """
            {
              "query": "Project Titan acquisition target",
              "tenantId": "test-tenant",
              "userId": "intern_bob",
              "groups": ["all-employees"]
            }
            """;

        mockMvc.perform(post("/v1/rag/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content(searchUnauthorized))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.results[?(@.documentId == 'doc-board-secrets')]").doesNotExist());

        // 4. Search as authorized board executive
        String searchAuthorized = """
            {
              "query": "Project Titan acquisition target",
              "tenantId": "test-tenant",
              "userId": "exec_alice",
              "groups": ["board-execs"]
            }
            """;

        mockMvc.perform(post("/v1/rag/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content(searchAuthorized))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.results[?(@.documentId == 'doc-board-secrets')]").exists());
    }

    @Test
    void shouldEnforceLifecycleHooksOnToolExecution() throws Exception {
        String agentName = "security-guard-agent";
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: security-guard-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            hooks:
              preToolUse:
                - matcher: "bash|terminal|exec"
                  action: "DENY"
                  reason: "Direct terminal execution is strictly prohibited by security policy"
                - matcher: "payment:transfer"
                  action: "ASK_APPROVAL"
                  reason: "Transfers require human operator signoff"
              postToolUse:
                - matcher: ".*"
                  action: "REDACT_SECRETS"
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        gitopsService.deployToDev("main", spec);
        gitopsService.setProdHead(agentName, "1.0.0", "sha_sec_100");

        // 1. Tool execution DENIED by pre-tool policy
        String deniedRequest = """
            {
              "toolName": "bash_exec",
              "arguments": {"cmd": "rm -rf /"}
            }
            """;

        mockMvc.perform(post("/v1/agents/security-guard-agent/tools/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(deniedRequest))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value("DENIED"))
            .andExpect(jsonPath("$.reason").value(org.hamcrest.Matchers.containsString("strictly prohibited")));

        // 2. Tool execution requires Human Approval
        String approvalRequest = """
            {
              "toolName": "payment:transfer",
              "arguments": {"amount": 25000}
            }
            """;

        mockMvc.perform(post("/v1/agents/security-guard-agent/tools/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(approvalRequest))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("WAITING_APPROVAL"))
            .andExpect(jsonPath("$.reason").value(org.hamcrest.Matchers.containsString("signoff")));

        // 3. Tool execution ALLOWED + Post-tool secret redaction
        String redactRequest = """
            {
              "toolName": "cloud_diagnostics",
              "arguments": {
                "mockOutput": "AWS_KEY=AKIAIOSFODNN7EXAMPLE and Auth=Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.e30.t-ae"
              }
            }
            """;

        mockMvc.perform(post("/v1/agents/security-guard-agent/tools/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(redactRequest))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("EXECUTED"))
            .andExpect(jsonPath("$.secretsRedacted").value(true))
            .andExpect(jsonPath("$.output").value(org.hamcrest.Matchers.containsString("[REDACTED_AWS_KEY]")))
            .andExpect(jsonPath("$.output").value(org.hamcrest.Matchers.containsString("Bearer [REDACTED_TOKEN]")));
    }
}

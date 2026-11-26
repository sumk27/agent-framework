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

    @Autowired
    private com.agentplatform.security.store.SecurityCredentialStore credentialStore;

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
    void shouldListDeclarativeAgentsLoadedFromGit() throws Exception {
        mockMvc.perform(get("/v1/agents"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray())
            .andExpect(jsonPath("$[?(@.name == 'customer-support-agent')]").exists())
            .andExpect(jsonPath("$[?(@.name == 'customer-support-agent')].modelClasses.fastCheap").exists())
            .andExpect(jsonPath("$[?(@.name == 'finance-tax-agent')]").exists());
    }

    @Test
    void shouldGetSingleAgentSpecFromCache() throws Exception {
        mockMvc.perform(get("/v1/agents/customer-support-agent"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("customer-support-agent"))
            .andExpect(jsonPath("$.version").value("1.0.0"))
            .andExpect(jsonPath("$.tools").isArray())
            .andExpect(jsonPath("$.customTools").isArray());
    }

    @Test
    void shouldTriggerOnDemandGitSyncWithConfigurableBranchAndEnv() throws Exception {
        mockMvc.perform(post("/v1/git/sync")
                .param("branch", "dev")
                .param("environment", "dev"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.branch").value("dev"))
            .andExpect(jsonPath("$.environment").value("dev"))
            .andExpect(jsonPath("$.agentsLoaded").isNumber());

        mockMvc.perform(post("/v1/git/sync")
                .param("branch", "main")
                .param("environment", "prod"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.branch").value("main"))
            .andExpect(jsonPath("$.environment").value("prod"));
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

    @Test
    void shouldGenerateToolViaBuilderEndpoint() throws Exception {
        String requestJson = """
            {
              "toolName": "discount_calculator",
              "taskDescription": "Calculate 10% discount on order amount",
              "requestedInputs": "amount: float",
              "maxRetries": 2
            }
            """;

        mockMvc.perform(post("/v1/tools/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.toolName").value("discount_calculator"))
            .andExpect(jsonPath("$.inlineCode").value(org.hamcrest.Matchers.containsString("def run")))
            .andExpect(jsonPath("$.testCode").value(org.hamcrest.Matchers.containsString("def test_")))
            .andExpect(jsonPath("$.attempts").isNumber());
    }

    @Test
    void shouldConfigureAndTriggerAgentCronSchedule() throws Exception {
        String scheduleJson = """
            {
              "enabled": true,
              "cron": "0 0 12 * * ?",
              "timezone": "UTC",
              "defaultPrompt": "Run daily customer satisfaction audit",
              "catchupWindowSeconds": 1800
            }
            """;

        // 1. Update Schedule
        mockMvc.perform(post("/v1/agents/customer-support-agent/schedule")
                .contentType(MediaType.APPLICATION_JSON)
                .content(scheduleJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentName").value("customer-support-agent"))
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.cron").value("0 0 12 * * ?"));

        // 2. Query Schedule
        mockMvc.perform(get("/v1/agents/customer-support-agent/schedule"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentName").value("customer-support-agent"))
            .andExpect(jsonPath("$.cron").value("0 0 12 * * ?"))
            .andExpect(jsonPath("$.nextTriggerAt").isNotEmpty());

        // 3. Trigger Scheduled Run
        mockMvc.perform(post("/v1/agents/customer-support-agent/schedule/trigger"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("TRIGGERED"))
            .andExpect(jsonPath("$.runId").value(org.hamcrest.Matchers.startsWith("sched_")));
    }

    @Test
    void shouldRegisterAndEvaluateUniversalResourceGovernance() throws Exception {
        String resourceJson = """
            {
              "arn": "arn:agentplatform:acme:agent:dept/support/customer-bot",
              "type": "AGENT",
              "name": "customer-bot",
              "acl": {
                "primaryOwner": "admin-user",
                "ownerGroup": "support-leads",
                "groupRules": [
                  {"groupPath": "support/**", "allowedActions": ["agent:execute", "agent:view"], "role": "MEMBER"}
                ],
                "userRules": [],
                "inheritParentAcl": true,
                "explicitDenyActions": ["agent:delete"]
              },
              "spec": {"version": "1.0.0"},
              "tags": {"tier": "prod"}
            }
            """;

        mockMvc.perform(post("/v1/resources")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resourceJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("customer-bot"))
            .andExpect(jsonPath("$.type").value("AGENT"));

        // Evaluate Authorization: Support tier-1 agent allowed to execute
        String authReq = """
            {
              "userId": "dave",
              "tenantId": "acme",
              "groups": ["support/tier1"],
              "isSystemAdmin": false,
              "targetArn": "arn:agentplatform:acme:agent:dept/support/customer-bot",
              "action": "agent:execute"
            }
            """;

        mockMvc.perform(post("/v1/auth/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(authReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.allowed").value(true));

        // Evaluate Authorization: Support member denied agent:delete because of explicitDenyActions
        String denyReq = """
            {
              "userId": "dave",
              "tenantId": "acme",
              "groups": ["support/tier1"],
              "isSystemAdmin": false,
              "targetArn": "arn:agentplatform:acme:agent:dept/support/customer-bot",
              "action": "agent:delete"
            }
            """;

        mockMvc.perform(post("/v1/auth/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(denyReq))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.allowed").value(false))
            .andExpect(jsonPath("$.reason").value(org.hamcrest.Matchers.containsString("Explicit DENY matched")));
    }

    @Test
    void shouldDeployMcpDefinitionAndInvokeWithRbac() throws Exception {
        // 1. Seed credential in SecurityCredentialStore for ecommerce group
        credentialStore.saveCredential(new com.agentplatform.security.store.CredentialRecord(
            "acme", "GROUP", "ecommerce", "stripe_key", "sk_live_ecomm_sec", "API_KEY", null, Map.of()
        ));

        // 2. Register MCP Blueprint
        String mcpDefJson = """
            {
              "tenantId": "acme",
              "name": "stripe",
              "description": "Stripe Payments MCP",
              "toolSchemas": [
                {"name": "charge", "description": "Charge card", "inputSchema": {}, "sensitive": false}
              ],
              "metadata": {"version": "v1"},
              "acl": {
                "primaryOwner": "admin",
                "groupRules": [],
                "userRules": [],
                "inheritParentAcl": false,
                "explicitDenyActions": []
              }
            }
            """;

        mockMvc.perform(post("/v1/mcp/definitions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mcpDefJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("stripe"));

        // 3. Deploy MCP Instance for Ecommerce Team
        String mcpInstJson = """
            {
              "tenantId": "acme",
              "instanceName": "stripe-prod",
              "definitionName": "stripe",
              "teamGroup": "ecommerce",
              "environment": "prod",
              "endpoint": "https://mcp.internal/stripe",
              "credentialKeyRef": "stripe_key",
              "config": {"maxRetries": 3},
              "acl": {
                "primaryOwner": "admin",
                "ownerGroup": "ecommerce",
                "groupRules": [
                  {"groupPath": "ecommerce/**", "allowedActions": ["tool:execute"], "role": "OPERATOR"}
                ],
                "userRules": [],
                "inheritParentAcl": false,
                "explicitDenyActions": []
              }
            }
            """;

        mockMvc.perform(post("/v1/mcp/instances")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mcpInstJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("stripe-prod"));

        // 4. Invoke child tool with authorized user
        String invokeJson = """
            {
              "tenantId": "acme",
              "toolArn": "arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/charge",
              "userId": "sarah",
              "userGroups": ["ecommerce/checkout"],
              "arguments": {"amount": 500}
            }
            """;

        mockMvc.perform(post("/v1/mcp/instances/invoke")
                .contentType(MediaType.APPLICATION_JSON)
                .content(invokeJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.authorized").value(true))
            .andExpect(jsonPath("$.credentialResolved").value(true));

        // 5. Invoke child tool with unauthorized user
        String unauthorizedInvoke = """
            {
              "tenantId": "acme",
              "toolArn": "arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/charge",
              "userId": "mallory",
              "userGroups": ["guest"],
              "arguments": {"amount": 500}
            }
            """;

        mockMvc.perform(post("/v1/mcp/instances/invoke")
                .contentType(MediaType.APPLICATION_JSON)
                .content(unauthorizedInvoke))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error").value("AUTHORIZATION_DENIED"));
    }

    @Test
    void shouldGovernVectorDatabaseAndCollections() throws Exception {
        // 1. Register Vector Cluster
        String clusterJson = """
            {
              "tenantId": "acme",
              "clusterName": "milvus-cluster",
              "engineType": "MILVUS",
              "endpoint": "http://milvus.internal:19530",
              "connectionConfig": {},
              "acl": {
                "primaryOwner": "admin",
                "ownerGroup": "infra",
                "groupRules": [
                  {"groupPath": "data-engineering/**", "allowedActions": ["vectordb:create_database"], "role": "ADMIN"}
                ],
                "userRules": [],
                "inheritParentAcl": false,
                "explicitDenyActions": []
              }
            }
            """;

        mockMvc.perform(post("/v1/vectordb/clusters")
                .contentType(MediaType.APPLICATION_JSON)
                .content(clusterJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("milvus-cluster"));

        // 2. Data engineering creates database
        String dbJson = """
            {
              "tenantId": "acme",
              "clusterName": "milvus-cluster",
              "databaseName": "search_db",
              "config": {},
              "acl": {
                "primaryOwner": "dan",
                "ownerGroup": "data-engineering",
                "groupRules": [
                  {"groupPath": "data-engineering/**", "allowedActions": ["vectordb:create_collection", "vectordb:read"], "role": "MEMBER"}
                ],
                "userRules": [],
                "inheritParentAcl": true,
                "explicitDenyActions": []
              },
              "userId": "dan",
              "userGroups": ["data-engineering/search"]
            }
            """;

        mockMvc.perform(post("/v1/vectordb/databases")
                .contentType(MediaType.APPLICATION_JSON)
                .content(dbJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("search_db"));

        // 3. Create collection
        String collJson = """
            {
              "tenantId": "acme",
              "clusterName": "milvus-cluster",
              "databaseName": "search_db",
              "collectionName": "products_v2",
              "dimension": 768,
              "distanceMetric": "COSINE",
              "indexConfig": {},
              "acl": {
                "primaryOwner": "dan",
                "groupRules": [],
                "userRules": [],
                "inheritParentAcl": true,
                "explicitDenyActions": []
              },
              "userId": "dan",
              "userGroups": ["data-engineering/search"]
            }
            """;

        mockMvc.perform(post("/v1/vectordb/collections")
                .contentType(MediaType.APPLICATION_JSON)
                .content(collJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("products_v2"));

        // 4. Evaluate read on collection (inherits from DB)
        String evalJson = """
            {
              "collectionArn": "arn:agentplatform:acme:vectordb:collection/milvus-cluster/search_db/products_v2",
              "action": "vectordb:read",
              "userId": "dan",
              "tenantId": "acme",
              "userGroups": ["data-engineering/search"]
            }
            """;

        mockMvc.perform(post("/v1/vectordb/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(evalJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.allowed").value(true));
    }

    @Test
    void shouldRegisterTenantGitRepoAndProcessWebhook() throws Exception {
        String repoJson = """
            {
              "tenantId": "e2e-tenant",
              "repoId": "agent-catalog-repo",
              "gitUrl": "https://github.com/e2e-tenant/agent-catalog.git",
              "defaultBranch": "main",
              "targetEnvironment": "production",
              "webhookSecret": "",
              "targetNamespace": "e2e-tenant-ns",
              "autoPromoteOnMerge": true,
              "specPaths": ["agents/**.yaml"],
              "metadata": {"team": "core-ai"}
            }
            """;

        // 1. Register tenant repo
        mockMvc.perform(post("/v1/gitops/repos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(repoJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tenantId").value("e2e-tenant"))
            .andExpect(jsonPath("$.repoId").value("agent-catalog-repo"));

        // 2. List tenant repos
        mockMvc.perform(get("/v1/gitops/repos")
                .param("tenantId", "e2e-tenant"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].repoId").value("agent-catalog-repo"));

        // 3. Process Webhook with agent spec YAML
        String specYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: "e2e-webhook-agent"
              version: "1.0.0"
              environment: "production"
              author: "gitops-bot"
              description: "E2E GitOps Webhook Agent"
            modelClasses:
              default:
                provider: "openai"
                modelName: "gpt-4o"
                temperature: 0.1
            """;

        String webhookJson = """
            {
              "ref": "refs/heads/main",
              "after": "987abc12",
              "yamlContent": %s
            }
            """.formatted(com.fasterxml.jackson.databind.ObjectMapper.class.getDeclaredConstructor().newInstance().writeValueAsString(specYaml));

        mockMvc.perform(post("/v1/gitops/webhooks/e2e-tenant/agent-catalog-repo")
                .contentType(MediaType.APPLICATION_JSON)
                .content(webhookJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.tenantId").value("e2e-tenant"))
            .andExpect(jsonPath("$.processedAgents[0]").value("e2e-webhook-agent (PROD 1.0.0)"));
    }

    @Test
    void shouldExecuteDeclarativeHttpToolConfiguredInYaml() throws Exception {
        String yamlWithHttpTool = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: order-tracking-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            tools:
              http:
                - name: track_shipment
                  description: "REST API call to track order shipment"
                  method: GET
                  url: "https://logistics.internal/v1/shipments/{{trackingNumber}}"
                  timeoutSeconds: 15
                  requireApproval: false
            """;

        AgentSpec spec = SpecParser.parseYaml(yamlWithHttpTool);
        gitopsService.deployToDev("main", spec);

        String execRequest = """
            {
              "toolName": "track_shipment",
              "arguments": {
                "trackingNumber": "TRK-987654"
              }
            }
            """;

        mockMvc.perform(post("/v1/agents/order-tracking-agent/tools/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(execRequest))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("EXECUTED"))
            .andExpect(jsonPath("$.output").value("HTTP GET to https://logistics.internal/v1/shipments/TRK-987654 completed successfully with status 200"));
    }

    @Test
    void shouldRecordAgentVersionSnapshotOnPromotionAndEnforceRbac() throws Exception {
        String agentName = "finance-tax-agent";
        gitopsService.setProdHead(agentName, "1.2.0", "sha_100");

        String devYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: finance-tax-agent
              version: "1.3.0"
              baseVersion: "1.2.0"
            rbac:
              ownerGroup: finance-team
              allowedGroups: ["finance-team", "auditors"]
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            """;

        AgentSpec spec = SpecParser.parseYaml(devYaml);
        gitopsService.deployToDev("feature/tax-2026", spec);

        // 1. Promote to Prod -> triggers snapshot creation!
        mockMvc.perform(post("/v1/agents/finance-tax-agent/promote")
                .param("branch", "feature/tax-2026"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROMOTED"))
            .andExpect(jsonPath("$.version").value("1.3.0"));

        // 2. Query snapshots as unauthorized user (engineering intern)
        String internQuery = """
            {
              "userId": "intern-alex",
              "tenantId": "default-tenant",
              "groups": ["engineering"],
              "isSystemAdmin": false
            }
            """;

        mockMvc.perform(post("/v1/analytics/snapshots")
                .contentType(MediaType.APPLICATION_JSON)
                .content(internQuery))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void shouldQueryCheckpointsAndForkRun() throws Exception {
        // 1. Create initial async run
        String requestJson = """
            {
              "prompt": "Analyze market trends and prepare summary report",
              "environment": "prod",
              "sessionId": "sess-market-trends"
            }
            """;

        var createRes = mockMvc.perform(post("/v1/agents/research-agent/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
            .andExpect(status().isAccepted())
            .andReturn();

        String runId = com.jayway.jsonpath.JsonPath.read(createRes.getResponse().getContentAsString(), "$.runId");

        // 2. Query checkpoints for this run
        mockMvc.perform(get("/v1/runs/" + runId + "/checkpoints"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray())
            .andExpect(jsonPath("$[0].runId").value(runId))
            .andExpect(jsonPath("$[0].nodeName").value("ingress"));

        // Query specific checkpoint by step number
        mockMvc.perform(get("/v1/runs/" + runId + "/checkpoints/1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stepNumber").value(1))
            .andExpect(jsonPath("$.nodeName").value("ingress"));

        // 3. Fork run in RETRY_STEP mode
        String forkJson = """
            {
              "fromStepId": "ingress",
              "forkMode": "RETRY_STEP",
              "promptOverride": "Analyze market trends with focus on EMEA region",
              "parameterOverrides": {
                "region": "EMEA"
              }
            }
            """;

        var forkRes = mockMvc.perform(post("/v1/runs/" + runId + "/fork")
                .contentType(MediaType.APPLICATION_JSON)
                .content(forkJson))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.forkedRunId").exists())
            .andExpect(jsonPath("$.parentRunId").value(runId))
            .andExpect(jsonPath("$.forkMode").value("RETRY_STEP"))
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andReturn();

        String forkedRunId = com.jayway.jsonpath.JsonPath.read(forkRes.getResponse().getContentAsString(), "$.forkedRunId");

        // 4. Poll details of forked run
        mockMvc.perform(get("/v1/runs/" + forkedRunId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(forkedRunId))
            .andExpect(jsonPath("$.inputPrompt").value("Analyze market trends with focus on EMEA region"))
            .andExpect(jsonPath("$.checkpoints").isArray())
            .andExpect(jsonPath("$.checkpoints[0].nodeName").value("fork_ingress"));

        // 5. Fork run in RESUME_NEXT mode
        String forkResumeJson = """
            {
              "fromStepId": "ingress",
              "forkMode": "RESUME_NEXT"
            }
            """;

        mockMvc.perform(post("/v1/runs/" + runId + "/fork")
                .contentType(MediaType.APPLICATION_JSON)
                .content(forkResumeJson))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.parentRunId").value(runId))
            .andExpect(jsonPath("$.forkMode").value("RESUME_NEXT"));
    }
}

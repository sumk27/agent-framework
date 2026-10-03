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
}

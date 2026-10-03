package com.agentplatform.lifecycle;

import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PreDeploymentHealthValidatorTest {

    @Test
    @DisplayName("PreDeploymentHealthValidator: Passes when all unauthenticated tools and MCPs are healthy")
    void testAllToolsHealthyWithoutAuth() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: support-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["vat_calc", "search_mcp"]
            tools:
              local:
                - name: vat_calc
                  entrypoint: "tools/vat.py:calc"
                  healthCheckEntrypoint: "tools/vat.py:health"
                  description: "Calculates VAT"
              mcp:
                - name: search_mcp
                  scope: global
                  transport: http
                  url: "https://search.internal/mcp"
                  healthCheckPath: "/health"
                  requireAuthForHealth: false
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        PreDeploymentHealthValidator validator = new PreDeploymentHealthValidator(
            null,
            (mcp, token) -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                mcp.name(), "MCP", true, 200, "{\"status\":\"UP\"}", null
            ),
            tool -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                tool.name(), "LOCAL_TOOL", true, 200, "{\"ready\":true}", null
            )
        );

        var report = validator.validateAll(spec, "tenant-test");
        assertThat(report.allHealthy()).isTrue();
        assertThat(report.totalProbed()).isEqualTo(2);
        assertThat(report.healthyCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("PreDeploymentHealthValidator: Fails when MCP requires auth but credential is missing")
    void testMcpRequiresAuthMissingCredentialFails() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: secure-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["secure_mcp"]
            tools:
              mcp:
                - name: secure_mcp
                  scope: group
                  transport: sse
                  url: "https://secure.internal/rpc"
                  healthCheckPath: "/healthz"
                  requireAuthForHealth: true
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        DynamoSecurityStore emptyStore = new DynamoSecurityStore();

        PreDeploymentHealthValidator validator = new PreDeploymentHealthValidator(
            emptyStore,
            (mcp, token) -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                mcp.name(), "MCP", token != null, token != null ? 200 : 401, null, null
            ),
            tool -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                tool.name(), "LOCAL_TOOL", true, 200, null, null
            )
        );

        var report = validator.validateAll(spec, "tenant-test");
        assertThat(report.allHealthy()).isFalse();
        assertThat(report.results()).hasSize(1);
        assertThat(report.results().get(0).statusCode()).isEqualTo(401);
        assertThat(report.results().get(0).error()).contains("Authentication required for health probe but no credential found");
    }

    @Test
    @DisplayName("PreDeploymentHealthValidator: Passes when MCP requires auth and valid credential is in store")
    void testMcpRequiresAuthValidCredentialSucceeds() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: enterprise-agent
              version: "1.0.0"
            rbac:
              ownerGroup: "finance-team"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["billing_mcp"]
            tools:
              mcp:
                - name: billing_mcp
                  scope: group
                  transport: sse
                  url: "https://billing.internal/mcp"
                  healthCheckPath: "/api/health"
                  requireAuthForHealth: true
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);
        DynamoSecurityStore store = new DynamoSecurityStore();

        // Seed valid credential under tenant + GROUP + ownerGroup + billing_mcp
        store.saveCredential(new CredentialRecord(
            "tenant-prod",
            "GROUP",
            "finance-team",
            "billing_mcp",
            "valid-bearer-token-xyz",
            "BEARER",
            Instant.now().plus(2, ChronoUnit.HOURS),
            Map.of("role", "health-prober")
        ));

        PreDeploymentHealthValidator validator = new PreDeploymentHealthValidator(
            store,
            (mcp, token) -> {
                if ("valid-bearer-token-xyz".equals(token)) {
                    return new PreDeploymentHealthValidator.ToolHealthCheckResult(
                        mcp.name(), "MCP", true, 200, "{\"status\":\"HEALTHY\"}", null
                    );
                } else {
                    return new PreDeploymentHealthValidator.ToolHealthCheckResult(
                        mcp.name(), "MCP", false, 401, null, "Invalid or missing token"
                    );
                }
            },
            tool -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                tool.name(), "LOCAL_TOOL", true, 200, null, null
            )
        );

        var report = validator.validateAll(spec, "tenant-prod");
        assertThat(report.allHealthy()).isTrue();
        assertThat(report.healthyCount()).isEqualTo(1);
        assertThat(report.results().get(0).details()).contains("HEALTHY");
    }

    @Test
    @DisplayName("PreDeploymentHealthValidator: Fails when local tool health probe reports failure")
    void testLocalToolHealthCheckFailureBlocksDeployment() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: order-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["db_lookup"]
            tools:
              local:
                - name: db_lookup
                  entrypoint: "tools/db.py:query"
                  healthCheckEntrypoint: "tools/db.py:health_check"
                  description: "Database queries"
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        PreDeploymentHealthValidator validator = new PreDeploymentHealthValidator(
            null,
            (mcp, token) -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                mcp.name(), "MCP", true, 200, null, null
            ),
            tool -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                tool.name(), "LOCAL_TOOL", false, 503, null, "Database connection refused"
            )
        );

        var report = validator.validateAll(spec, "tenant-prod");
        assertThat(report.allHealthy()).isFalse();
        assertThat(report.results().get(0).healthy()).isFalse();
        assertThat(report.results().get(0).error()).contains("Database connection refused");
    }

    @Test
    @DisplayName("GitOpsSyncService: Blocks promotion to production when pre-deployment health check fails")
    void testGitOpsPromotionBlockedWhenHealthValidationFails() throws Exception {
        String devYaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: customer-support-agent
              version: "1.1.0"
              baseVersion: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
                tools: ["zendesk_mcp"]
            tools:
              mcp:
                - name: zendesk_mcp
                  scope: global
                  transport: http
                  url: "https://zendesk.down/mcp"
                  healthCheckPath: "/health"
                  requireAuthForHealth: false
            """;

        AgentSpec devSpec = SpecParser.parseYaml(devYaml);

        // Health validator reports zendesk_mcp is offline
        PreDeploymentHealthValidator failingValidator = new PreDeploymentHealthValidator(
            null,
            (mcp, token) -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                mcp.name(), "MCP", false, 503, null, "Connection refused: https://zendesk.down/mcp/health"
            ),
            tool -> new PreDeploymentHealthValidator.ToolHealthCheckResult(
                tool.name(), "LOCAL_TOOL", true, 200, null, null
            )
        );

        GitOpsSyncService gitops = new GitOpsSyncService(failingValidator, "tenant-prod");
        gitops.setProdHead("customer-support-agent", "1.0.0", "sha_100");
        gitops.deployToDev("feature/add-crm", devSpec);

        // Attempting promotion MUST be blocked by PreDeploymentHealthValidationException!
        assertThatThrownBy(() -> gitops.promoteToProd("customer-support-agent", "feature/add-crm"))
            .isInstanceOf(PreDeploymentHealthValidationException.class)
            .hasMessageContaining("Pre-deployment health validation failed")
            .hasMessageContaining("1 of 1 tools unhealthy");
    }
}

package com.agentplatform.mcp;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.mcp.registry.*;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.*;
import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.InMemorySecurityStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MCPRegistryServiceTest {

    private ResourceRegistry resourceRegistry;
    private HierarchicalRbacEvaluator rbacEvaluator;
    private InMemorySecurityStore credentialStore;
    private MCPRegistryService mcpService;

    @BeforeEach
    void setUp() {
        resourceRegistry = new ClusterConfigResourceRegistry(new InMemoryClusterConfigStore());
        rbacEvaluator = new HierarchicalRbacEvaluator();
        credentialStore = new InMemorySecurityStore();
        mcpService = new MCPRegistryService(resourceRegistry, rbacEvaluator, credentialStore);
    }

    @Test
    @DisplayName("Registers blueprint, deploys multiple team instances with distinct credentials and configs")
    void shouldRegisterBlueprintAndDeployMultiTeamInstances() {
        // 1. Register Stripe Blueprint with two tools
        MCPToolSchema lookupInvoice = new MCPToolSchema("lookup_invoice", "Lookup customer invoice", Map.of(), false);
        MCPToolSchema issueRefund = new MCPToolSchema("issue_refund", "Issue financial refund", Map.of(), true);
        MCPDefinition stripeDef = new MCPDefinition("stripe", "Stripe Payment Gateway", List.of(lookupInvoice, issueRefund), Map.of("version", "2024-04"));

        ResourceAcl blueprintAcl = ResourceAcl.defaultAcl("platform-admin", "platform-engineering");
        ResourceObject blueprintObj = mcpService.registerDefinition("acme", stripeDef, blueprintAcl);

        assertThat(blueprintObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:mcp:def/stripe");
        assertThat(mcpService.listDefinitions("acme")).hasSize(1);

        // 2. Store credentials for Team Ecommerce and Team B2B
        credentialStore.saveCredential(new CredentialRecord("acme", "GROUP", "ecommerce", "stripe_api_key", "sk_test_ecommerce_123", "API_KEY", null, Map.of()));
        credentialStore.saveCredential(new CredentialRecord("acme", "GROUP", "b2b", "stripe_api_key", "sk_live_b2b_999", "API_KEY", null, Map.of()));

        // 3. Deploy Ecommerce Dev Instance
        MCPInstance ecommDev = new MCPInstance(
            "stripe-dev",
            "stripe",
            "ecommerce",
            "dev",
            "https://dev-mcp.internal/stripe",
            "stripe_api_key",
            Map.of("rateLimit", 10)
        );
        ResourceAcl ecommAcl = new ResourceAcl(
            "alice",
            "ecommerce",
            List.of(new ResourceAcl.GroupAccessRule("ecommerce/**", Set.of("tool:execute"), "DEVELOPER")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject ecommInstanceObj = mcpService.deployInstance("acme", ecommDev, ecommAcl);
        assertThat(ecommInstanceObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:mcp:instance/ecommerce/dev/stripe-dev");

        // 4. Deploy B2B Prod Instance
        MCPInstance b2bProd = new MCPInstance(
            "stripe-prod",
            "stripe",
            "b2b",
            "prod",
            "https://prod-mcp.internal/stripe",
            "stripe_api_key",
            Map.of("rateLimit", 1000)
        );
        ResourceAcl b2bAcl = new ResourceAcl(
            "bob",
            "b2b",
            List.of(new ResourceAcl.GroupAccessRule("b2b/fintech/**", Set.of("tool:execute"), "ADMIN")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject b2bInstanceObj = mcpService.deployInstance("acme", b2bProd, b2bAcl);
        assertThat(b2bInstanceObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:mcp:instance/b2b/prod/stripe-prod");

        // 5. Verify child tools auto-created for each instance
        List<ResourceObject> ecommTools = mcpService.listInstanceTools(ecommInstanceObj.arn());
        assertThat(ecommTools).hasSize(2)
            .extracting(ResourceObject::name)
            .containsExactlyInAnyOrder("lookup_invoice", "issue_refund");

        // 6. Test Team-Scoped Credential Resolution
        UserPrincipal ecommCaller = new UserPrincipal("alice", "acme", List.of("ecommerce/checkout"), false);
        Optional<String> ecommCred = mcpService.resolveInstanceCredential("acme", ecommInstanceObj.arn(), ecommCaller);
        assertThat(ecommCred).isPresent().contains("sk_test_ecommerce_123");

        UserPrincipal b2bCaller = new UserPrincipal("bob", "acme", List.of("b2b/fintech/leads"), false);
        Optional<String> b2bCred = mcpService.resolveInstanceCredential("acme", b2bInstanceObj.arn(), b2bCaller);
        assertThat(b2bCred).isPresent().contains("sk_live_b2b_999");

        // 7. Verify RBAC on child tool invocation
        ResourceArn ecommToolArn = ResourceArn.parse(ecommInstanceObj.arn().toArnString() + "/tool/lookup_invoice");
        EvaluationResult authResult = mcpService.authorizeToolInvocation(ecommToolArn, ecommCaller, null);
        assertThat(authResult.allowed()).isTrue();

        // Cross-team attempt: Ecommerce caller trying to invoke B2B tool
        ResourceArn b2bToolArn = ResourceArn.parse(b2bInstanceObj.arn().toArnString() + "/tool/lookup_invoice");
        EvaluationResult crossResult = mcpService.authorizeToolInvocation(b2bToolArn, ecommCaller, null);
        assertThat(crossResult.allowed()).isFalse();
    }

    @Test
    @DisplayName("Resolves On-Behalf-Of (OBO) user-delegated OAuth access token before falling back to team/service key")
    void shouldResolveOnBehalfOfUserDelegatedOAuthToken() {
        // Deploy Jira Instance
        MCPToolSchema createIssue = new MCPToolSchema("create_issue", "Creates Jira issue", Map.of(), false);
        MCPDefinition jiraDef = new MCPDefinition("jira", "Atlassian Jira", List.of(createIssue), Map.of());
        mcpService.registerDefinition("acme", jiraDef, ResourceAcl.defaultAcl("admin", "eng"));

        credentialStore.saveCredential(new CredentialRecord("acme", "GROUP", "eng", "jira_oauth_token", "team_shared_token_999", "OAUTH2", null, Map.of()));
        // Specific user "alice" has their own delegated personal access token:
        credentialStore.saveCredential(new CredentialRecord("acme", "USER", "user-alice", "jira_oauth_token", "alice_personal_oauth_token_123", "OAUTH2", null, Map.of()));

        MCPInstance jiraInstance = new MCPInstance("jira-prod", "jira", "eng", "prod", "https://jira.internal", "jira_oauth_token", Map.of());
        ResourceObject instanceObj = mcpService.deployInstance("acme", jiraInstance, ResourceAcl.defaultAcl("admin", "eng"));

        // When user-alice invokes the tool:
        UserPrincipal alicePrincipal = new UserPrincipal("user-alice", "acme", List.of("eng"), false);
        Optional<String> resolvedToken = mcpService.resolveInstanceCredential("acme", instanceObj.arn(), alicePrincipal);

        // Resolves ALICE's personal delegated OAuth token, not the team token!
        assertThat(resolvedToken).isPresent().contains("alice_personal_oauth_token_123");

        // When another user "bob" without personal token invokes the tool:
        UserPrincipal bobPrincipal = new UserPrincipal("user-bob", "acme", List.of("eng"), false);
        Optional<String> bobToken = mcpService.resolveInstanceCredential("acme", instanceObj.arn(), bobPrincipal);

        // Falls back to team shared token!
        assertThat(bobToken).isPresent().contains("team_shared_token_999");
    }
}

package com.agentplatform.security;

import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.AgentPrincipal;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import com.agentplatform.security.resource.ResourceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class HierarchicalRbacEvaluatorTest {

    private HierarchicalRbacEvaluator evaluator;
    private Map<ResourceArn, ResourceObject> registry;

    @BeforeEach
    void setUp() {
        evaluator = new HierarchicalRbacEvaluator();
        registry = new HashMap<>();
    }

    @Test
    @DisplayName("Sub-group path expansion grants parent group permissions to descendant members")
    void shouldInheritParentGroupPermissionsViaExpansion() {
        // Rule assigned to "engineering/fintech"
        ResourceArn mcpArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod");
        ResourceAcl acl = new ResourceAcl(
            "admin",
            null,
            List.of(new ResourceAcl.GroupAccessRule("engineering/fintech", Set.of("tool:execute"), "OPERATOR")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject mcpInstance = ResourceObject.create(mcpArn, ResourceType.MCP_INSTANCE, "stripe-prod", null, acl, Map.of(), Map.of());
        registry.put(mcpArn, mcpInstance);

        // Caller is in sub-group "engineering/fintech/billing"
        UserPrincipal caller = new UserPrincipal("alice", "acme", List.of("engineering/fintech/billing"), false);

        EvaluationResult result = evaluator.evaluate(caller, null, "tool:execute", mcpInstance, arn -> Optional.ofNullable(registry.get(arn)));
        assertThat(result.allowed()).isTrue();
        assertThat(result.matchedRule()).contains("GROUP_RULE");

        // Caller in unrelated group "engineering/frontend" should be denied
        UserPrincipal frontendCaller = new UserPrincipal("bob", "acme", List.of("engineering/frontend"), false);
        EvaluationResult deniedResult = evaluator.evaluate(frontendCaller, null, "tool:execute", mcpInstance, arn -> Optional.ofNullable(registry.get(arn)));
        assertThat(deniedResult.allowed()).isFalse();
    }

    @Test
    @DisplayName("Child tool inherits parent MCP Instance permissions when inheritParentAcl is true")
    void shouldInheritPermissionsFromParentInstance() {
        ResourceArn instanceArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod");
        ResourceAcl instanceAcl = new ResourceAcl(
            "admin",
            "engineering",
            List.of(new ResourceAcl.GroupAccessRule("engineering/**", Set.of("tool:execute"), "DEVELOPER")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject instanceObj = ResourceObject.create(instanceArn, ResourceType.MCP_INSTANCE, "stripe-prod", null, instanceAcl, Map.of(), Map.of());
        registry.put(instanceArn, instanceObj);

        // Child Tool inherits parent ACL
        ResourceArn toolArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/lookup_invoice");
        ResourceAcl toolAcl = new ResourceAcl("admin", null, List.of(), List.of(), true, Set.of());
        ResourceObject toolObj = ResourceObject.create(toolArn, ResourceType.MCP_TOOL, "lookup_invoice", instanceArn, toolAcl, Map.of(), Map.of());
        registry.put(toolArn, toolObj);

        UserPrincipal caller = new UserPrincipal("charlie", "acme", List.of("engineering/ecommerce/backend"), false);

        EvaluationResult result = evaluator.evaluate(caller, null, "tool:execute", toolObj, arn -> Optional.ofNullable(registry.get(arn)));
        assertThat(result.allowed()).isTrue();
    }

    @Test
    @DisplayName("Explicit DENY trumps any ALLOW rule in lineage")
    void explicitDenyTrumpsAllow() {
        ResourceArn instanceArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod");
        ResourceAcl instanceAcl = new ResourceAcl(
            "admin",
            "engineering",
            List.of(new ResourceAcl.GroupAccessRule("*", Set.of("tool:*"), "DEVELOPER")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject instanceObj = ResourceObject.create(instanceArn, ResourceType.MCP_INSTANCE, "stripe-prod", null, instanceAcl, Map.of(), Map.of());
        registry.put(instanceArn, instanceObj);

        // Sensitive tool has explicit deny on "tool:execute" for anyone
        ResourceArn refundToolArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/issue_refund");
        ResourceAcl refundAcl = new ResourceAcl(
            "admin",
            null,
            List.of(),
            List.of(),
            true,
            Set.of("tool:execute") // Explicit DENY
        );
        ResourceObject refundTool = ResourceObject.create(refundToolArn, ResourceType.MCP_TOOL, "issue_refund", instanceArn, refundAcl, Map.of(), Map.of());
        registry.put(refundToolArn, refundTool);

        UserPrincipal caller = new UserPrincipal("lead-dev", "acme", List.of("engineering/admins"), false);

        EvaluationResult result = evaluator.evaluate(caller, null, "tool:execute", refundTool, arn -> Optional.ofNullable(registry.get(arn)));
        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("Explicit DENY matched");
    }

    @Test
    @DisplayName("Confused Deputy Prevention: Denies when Agent boundary does not permit tool execution")
    void shouldPreventConfusedDeputy() {
        ResourceArn toolArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/issue_refund");
        ResourceAcl toolAcl = new ResourceAcl(
            "admin",
            "fintech",
            List.of(new ResourceAcl.GroupAccessRule("fintech/**", Set.of("tool:execute"), "ADMIN")),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject toolObj = ResourceObject.create(toolArn, ResourceType.MCP_TOOL, "issue_refund", null, toolAcl, Map.of(), Map.of());
        registry.put(toolArn, toolObj);

        // Caller has high permission (fintech/admin)
        UserPrincipal caller = new UserPrincipal("fintech-vp", "acme", List.of("fintech/leadership"), false);

        // Agent is a Customer Support agent bounded ONLY to readonly tools
        AgentPrincipal supportAgent = new AgentPrincipal(
            ResourceArn.parse("arn:agentplatform:acme:agent:dept/support/customer-bot"),
            Set.of("tool:read"), // Only read, NO tool:execute
            Set.of("arn:agentplatform:acme:mcp:instance/**"),
            List.of("support")
        );

        // Delegated execution evaluation: Caller is allowed, but Agent is NOT -> DENIED!
        EvaluationResult result = evaluator.evaluate(caller, supportAgent, "tool:execute", toolObj, arn -> Optional.ofNullable(registry.get(arn)));
        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("Confused Deputy Prevention");
    }
}

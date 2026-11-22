package com.agentplatform.security;

import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import com.agentplatform.security.resource.ResourceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceArnTest {

    @Test
    @DisplayName("Parses canonical ARN and reconstructs canonical string")
    void shouldParseCanonicalArn() {
        String arnStr = "arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod";
        ResourceArn arn = ResourceArn.parse(arnStr);

        assertThat(arn.partition()).isEqualTo("agentplatform");
        assertThat(arn.tenantId()).isEqualTo("acme");
        assertThat(arn.service()).isEqualTo("mcp");
        assertThat(arn.resourceType()).isEqualTo("instance");
        assertThat(arn.resourcePath()).isEqualTo("ecommerce/prod/stripe-prod");
        assertThat(arn.toArnString()).isEqualTo(arnStr);
    }

    @Test
    @DisplayName("Derives parent ARN deterministically in O(1)")
    void shouldDeriveParentArn() {
        ResourceArn toolArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/issue_refund");
        ResourceArn parent = toolArn.parentArn();

        assertThat(parent).isNotNull();
        assertThat(parent.toArnString()).isEqualTo("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod");

        ResourceArn instanceParent = parent.parentArn();
        assertThat(instanceParent).isNotNull();
        assertThat(instanceParent.toArnString()).isEqualTo("arn:agentplatform:acme:mcp:instance/ecommerce/prod");

        ResourceArn rootArn = ResourceArn.parse("arn:agentplatform:acme:mcp:def/stripe");
        assertThat(rootArn.parentArn()).isNull();
    }

    @Test
    @DisplayName("Correctly matches wildcards (* and **)")
    void shouldMatchWildcardPatterns() {
        ResourceArn arn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod");

        assertThat(arn.matches("*")).isTrue();
        assertThat(arn.matches("arn:agentplatform:acme:mcp:instance/**")).isTrue();
        assertThat(arn.matches("arn:agentplatform:acme:mcp:instance/ecommerce/*/*")).isTrue();
        assertThat(arn.matches("arn:agentplatform:acme:mcp:instance/finance/**")).isFalse();
    }

    @Test
    @DisplayName("Throws exception on malformed ARN")
    void shouldRejectMalformedArn() {
        assertThatThrownBy(() -> ResourceArn.parse("not-an-arn"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ResourceArn.parse("arn:agentplatform:acme:mcp"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Creates and instantiates ResourceObject with ResourceAcl")
    void shouldCreateResourceObject() {
        ResourceArn arn = ResourceArn.of("acme", "mcp", "instance", "ecommerce/prod/stripe-prod");
        ResourceAcl acl = new ResourceAcl(
            "admin-user",
            "engineering/fintech",
            List.of(new ResourceAcl.GroupAccessRule("engineering/fintech/*", Set.of("tool:*"), "ADMIN")),
            List.of(new ResourceAcl.UserAccessRule("bob", Set.of("tool:read"), "VIEWER")),
            true,
            Set.of("tool:admin_override")
        );

        ResourceObject obj = ResourceObject.create(
            arn,
            ResourceType.MCP_INSTANCE,
            "stripe-prod",
            null,
            acl,
            Map.of("apiKeyRef", "stripe-prod-key"),
            Map.of("env", "prod")
        );

        assertThat(obj.arn()).isEqualTo(arn);
        assertThat(obj.type()).isEqualTo(ResourceType.MCP_INSTANCE);
        assertThat(obj.acl().primaryOwner()).isEqualTo("admin-user");
        assertThat(obj.acl().explicitDenyActions()).contains("tool:admin_override");
        assertThat(obj.spec()).containsEntry("apiKeyRef", "stripe-prod-key");
    }
}

package com.agentplatform.security;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.security.resource.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ClusterConfigResourceRegistryTest {

    private InMemoryClusterConfigStore store;
    private ClusterConfigResourceRegistry registry;

    @BeforeEach
    void setUp() {
        store = new InMemoryClusterConfigStore();
        registry = new ClusterConfigResourceRegistry(store);
    }

    @Test
    @DisplayName("Registers, retrieves, and lists resources across tenants and types")
    void shouldRegisterAndRetrieveResources() {
        ResourceArn mcpArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/fintech/prod/stripe-prod");
        ResourceAcl acl = ResourceAcl.defaultAcl("admin", "fintech");
        ResourceObject mcp = ResourceObject.create(mcpArn, ResourceType.MCP_INSTANCE, "stripe-prod", null, acl, Map.of("timeout", 30), Map.of("env", "prod"));

        registry.register(mcp);

        Optional<ResourceObject> fetched = registry.get(mcpArn);
        assertThat(fetched).isPresent();
        assertThat(fetched.get().name()).isEqualTo("stripe-prod");
        assertThat(fetched.get().spec()).containsEntry("timeout", 30);

        List<ResourceObject> allAcme = registry.listByTenant("acme");
        assertThat(allAcme).hasSize(1);

        List<ResourceObject> instances = registry.listByType("acme", ResourceType.MCP_INSTANCE);
        assertThat(instances).hasSize(1);

        List<ResourceObject> defs = registry.listByType("acme", ResourceType.MCP_DEF);
        assertThat(defs).isEmpty();
    }

    @Test
    @DisplayName("Lists child resources by parent ARN")
    void shouldListByParentArn() {
        ResourceArn parentArn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/fintech/prod/stripe-prod");
        ResourceObject parent = ResourceObject.create(parentArn, ResourceType.MCP_INSTANCE, "stripe-prod", null, ResourceAcl.defaultAcl("admin", "fintech"), Map.of(), Map.of());
        registry.register(parent);

        ResourceArn tool1Arn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/fintech/prod/stripe-prod/tool/refund");
        ResourceObject tool1 = ResourceObject.create(tool1Arn, ResourceType.MCP_TOOL, "refund", parentArn, ResourceAcl.defaultAcl("admin", "fintech"), Map.of(), Map.of());

        ResourceArn tool2Arn = ResourceArn.parse("arn:agentplatform:acme:mcp:instance/fintech/prod/stripe-prod/tool/lookup");
        ResourceObject tool2 = ResourceObject.create(tool2Arn, ResourceType.MCP_TOOL, "lookup", parentArn, ResourceAcl.defaultAcl("admin", "fintech"), Map.of(), Map.of());

        registry.register(tool1);
        registry.register(tool2);

        List<ResourceObject> children = registry.listByParent(parentArn);
        assertThat(children).hasSize(2)
            .extracting(ResourceObject::name)
            .containsExactlyInAnyOrder("refund", "lookup");
    }

    @Test
    @DisplayName("Updates ACL on existing resource")
    void shouldUpdateAcl() {
        ResourceArn arn = ResourceArn.parse("arn:agentplatform:acme:vectordb:database/qdrant/finance");
        ResourceObject db = ResourceObject.create(arn, ResourceType.VECTOR_DB, "finance", null, ResourceAcl.defaultAcl("admin", "fintech"), Map.of(), Map.of());
        registry.register(db);

        ResourceAcl newAcl = new ResourceAcl("admin", "fintech", List.of(), List.of(), false, Set.of("db:drop"));
        registry.updateAcl(arn, newAcl);

        ResourceObject updated = registry.get(arn).orElseThrow();
        assertThat(updated.acl().explicitDenyActions()).contains("db:drop");
        assertThat(updated.acl().inheritParentAcl()).isFalse();
    }
}

package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class DynamoAgentRepositoryTest {

    @Test
    @DisplayName("DynamoAgentRepository persists and queries specs and versions across tenants")
    void testDynamoAgentRepositoryOperations() {
        DynamoAgentRepository repo = new DynamoAgentRepository();

        AgentSpec specV1 = new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new MetadataDef("order-bot", "v1.0.0", "v1.0.0", "dev", "author", "Order assistant", List.of("orders")),
            null, Map.of(), List.of(), null, null, null, null, null, null, null
        );

        AgentSpec specV2 = new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new MetadataDef("order-bot", "v2.0.0", "v1.0.0", "dev", "author", "Upgraded order assistant", List.of("orders")),
            null, Map.of(), List.of(), null, null, null, null, null, null, null
        );

        repo.saveSpec("acme-corp", specV1);
        repo.saveSpec("acme-corp", specV2);

        // Get single spec
        Optional<AgentSpec> retrieved = repo.getSpec("acme-corp", "order-bot", "v1.0.0");
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().metadata().description()).isEqualTo("Order assistant");

        // List versions
        List<AgentSpec> versions = repo.listVersions("acme-corp", "order-bot");
        assertThat(versions).hasSize(2);

        // List active
        List<AgentSpec> active = repo.listActiveByEnvironment("acme-corp", "dev");
        assertThat(active).hasSize(2);

        // Update status
        repo.updateStatus("acme-corp", "order-bot", "v1.0.0", "DEPRECATED");
        List<AgentSpec> activeAfterDeprecate = repo.listActiveByEnvironment("acme-corp", "dev");
        assertThat(activeAfterDeprecate).hasSize(1);
        assertThat(activeAfterDeprecate.getFirst().metadata().version()).isEqualTo("v2.0.0");
    }
}

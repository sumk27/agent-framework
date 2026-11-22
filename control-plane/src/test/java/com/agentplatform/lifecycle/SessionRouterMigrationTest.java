package com.agentplatform.lifecycle;

import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SessionRouterMigrationTest {

    private final InMemoryStorage storage = new InMemoryStorage();
    private final SessionRouter sessionRouter = new SessionRouter();

    private AgentSpec createSpec(String name, String version, VersionMigrationPolicy policy) {
        MetadataDef metadata = new MetadataDef(
            name,
            version,
            null,
            "prod",
            "team",
            "Migration test agent",
            List.of(),
            policy
        );
        return new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            metadata,
            "Prompt",
            null,
            null,
            Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)),
            List.of(new StepDef("step_1", "FAST_CHEAP", null, List.of(), 60)),
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    @Test
    @DisplayName("PIN_TO_OLD: Session pinned to v1.0.0 continues on v1.0.0 even after v2.0.0 is deployed")
    void testSessionPinnedToOldVersionDrainsSafely() {
        String agent = "triage-bot";
        String sessionId = "sess-drain-123";

        AgentSpec v1 = createSpec(agent, "1.0.0", VersionMigrationPolicy.PIN_TO_OLD);
        AgentSpec v2 = createSpec(agent, "2.0.0", VersionMigrationPolicy.PIN_TO_OLD);

        storage.saveSpec("default-tenant", v1);
        storage.saveSpec("default-tenant", v2);

        // Turn 1: session starts on v1.0.0
        String vTurn1 = sessionRouter.resolveVersion(sessionId, agent, "1.0.0", storage);
        assertThat(vTurn1).isEqualTo("1.0.0");

        // Deployment occurs: active production head becomes 2.0.0!
        // Turn 2: in-flight session must remain on 1.0.0
        String vTurn2 = sessionRouter.resolveVersion(sessionId, agent, "2.0.0", storage);
        assertThat(vTurn2).isEqualTo("1.0.0");
    }

    @Test
    @DisplayName("RESTART_WITH_NEW: In-flight session migrates to new version when policy is RESTART_WITH_NEW")
    void testSessionMigratesOnRestartWithNew() {
        String agent = "fast-bot";
        String sessionId = "sess-restart-456";

        AgentSpec v1 = createSpec(agent, "1.0.0", VersionMigrationPolicy.PIN_TO_OLD);
        AgentSpec v2 = createSpec(agent, "2.0.0", VersionMigrationPolicy.RESTART_WITH_NEW);

        storage.saveSpec("default-tenant", v1);
        storage.saveSpec("default-tenant", v2);

        // Turn 1 on v1.0.0
        String vTurn1 = sessionRouter.resolveVersion(sessionId, agent, "1.0.0", storage);
        assertThat(vTurn1).isEqualTo("1.0.0");

        // Deployment occurs with RESTART_WITH_NEW policy!
        String vTurn2 = sessionRouter.resolveVersion(sessionId, agent, "2.0.0", storage);
        assertThat(vTurn2).isEqualTo("2.0.0");
    }

    @Test
    @DisplayName("TRANSFER_TO_NEW: In-flight session hot-swaps to new version when policy is TRANSFER_TO_NEW")
    void testSessionMigratesOnTransferToNew() {
        String agent = "hot-swap-bot";
        String sessionId = "sess-transfer-789";

        AgentSpec v1 = createSpec(agent, "1.0.0", VersionMigrationPolicy.PIN_TO_OLD);
        AgentSpec v2 = createSpec(agent, "2.0.0", VersionMigrationPolicy.TRANSFER_TO_NEW);

        storage.saveSpec("default-tenant", v1);
        storage.saveSpec("default-tenant", v2);

        // Turn 1 on v1.0.0
        String vTurn1 = sessionRouter.resolveVersion(sessionId, agent, "1.0.0", storage);
        assertThat(vTurn1).isEqualTo("1.0.0");

        // Deployment occurs with TRANSFER_TO_NEW policy!
        String vTurn2 = sessionRouter.resolveVersion(sessionId, agent, "2.0.0", storage);
        assertThat(vTurn2).isEqualTo("2.0.0");
    }
}

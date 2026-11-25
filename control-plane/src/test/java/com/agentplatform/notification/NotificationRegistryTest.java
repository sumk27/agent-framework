package com.agentplatform.notification;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationRegistryTest {

    private InMemoryClusterConfigStore configStore;
    private NotificationRegistry registry;

    @BeforeEach
    void setUp() {
        configStore = new InMemoryClusterConfigStore();
        registry = new NotificationRegistry(configStore);
    }

    private AgentSpec createSpec(String name, String ownerGroup, List<String> channels, List<String> events) {
        return new AgentSpec(
                "agentplatform.io/v1alpha1",
                "AgentSpec",
                new MetadataDef(name, "1.0.0", null, "dev", "author", "desc", List.of()),
                null,
                null,
                new RBACConfig(ownerGroup, List.of(ownerGroup), List.of(), true),
                Map.of(),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "tool_calling",
                null,
                new NotificationConfig(channels, events)
        );
    }

    @Test
    @DisplayName("Explicit Channel Binding: Agent specifies channels by name")
    void testExplicitChannelBinding() {
        NotificationChannelDef ch1 = NotificationChannelDef.slack(
                "c1", "sre-slack", "default-tenant", "https://hooks.slack.com/services/sre", "sre-team", false, List.of()
        );
        NotificationChannelDef ch2 = NotificationChannelDef.slack(
                "c2", "finance-slack", "default-tenant", "https://hooks.slack.com/services/fin", "finance-team", false, List.of()
        );
        registry.registerChannel(ch1);
        registry.registerChannel(ch2);

        AgentSpec spec = createSpec("my-agent", "sre-team", List.of("sre-slack"), List.of());
        List<NotificationChannelDef> resolved = registry.resolveChannelsForAgent("default-tenant", spec, "PROMOTION_REQUESTED");

        assertThat(resolved).hasSize(1);
        assertThat(resolved.get(0).name()).isEqualTo("sre-slack");
    }

    @Test
    @DisplayName("Team Default Fallback: Spec has no channels, falls back to ownerGroup default channel")
    void testTeamDefaultFallback() {
        NotificationChannelDef sreDefault = NotificationChannelDef.slack(
                "c1", "sre-default-slack", "default-tenant", "https://hooks.slack.com/services/sre-def", "sre-team", true, List.of()
        );
        NotificationChannelDef finDefault = NotificationChannelDef.slack(
                "c2", "fin-default-slack", "default-tenant", "https://hooks.slack.com/services/fin-def", "finance-team", true, List.of()
        );
        registry.registerChannel(sreDefault);
        registry.registerChannel(finDefault);

        // Spec has NO explicit channels declared
        AgentSpec spec = createSpec("sre-agent", "sre-team", List.of(), List.of());
        List<NotificationChannelDef> resolved = registry.resolveChannelsForAgent("default-tenant", spec, "PROMOTION_REQUESTED");

        assertThat(resolved).hasSize(1);
        assertThat(resolved.get(0).name()).isEqualTo("sre-default-slack");
        assertThat(resolved.get(0).ownerGroup()).isEqualTo("sre-team");
    }

    @Test
    @DisplayName("Platform Default Fallback: Spec has no channels and no team default, falls back to platform default")
    void testPlatformDefaultFallback() {
        NotificationChannelDef platformDefault = new NotificationChannelDef(
                "c_plat", "platform-global-alerts", "default-tenant",
                NotificationChannelDef.ChannelType.SLACK, "https://hooks.slack.com/services/global",
                null, true, List.of(), Map.of(), true, Instant.now()
        );
        registry.registerChannel(platformDefault);

        // Spec belongs to a team with no team-specific default channel
        AgentSpec spec = createSpec("marketing-agent", "marketing-team", List.of(), List.of());
        List<NotificationChannelDef> resolved = registry.resolveChannelsForAgent("default-tenant", spec, "PROMOTION_REQUESTED");

        assertThat(resolved).hasSize(1);
        assertThat(resolved.get(0).name()).isEqualTo("platform-global-alerts");
        assertThat(resolved.get(0).isDefault()).isTrue();
    }

    @Test
    @DisplayName("Event Filtering: Channel only receives events it subscribed to")
    void testEventFiltering() {
        NotificationChannelDef promotionOnly = new NotificationChannelDef(
                "c1", "sre-promotions-only", "default-tenant",
                NotificationChannelDef.ChannelType.SLACK, "https://hooks.slack.com/services/promos",
                "sre-team", true, List.of("PROMOTION_REQUESTED", "PROMOTION_APPROVED"), Map.of(), true, Instant.now()
        );
        registry.registerChannel(promotionOnly);

        AgentSpec spec = createSpec("sre-agent", "sre-team", List.of(), List.of());

        // PROMOTION_REQUESTED matches
        List<NotificationChannelDef> r1 = registry.resolveChannelsForAgent("default-tenant", spec, "PROMOTION_REQUESTED");
        assertThat(r1).hasSize(1);

        // RUN_FAILED does NOT match
        List<NotificationChannelDef> r2 = registry.resolveChannelsForAgent("default-tenant", spec, "RUN_FAILED");
        assertThat(r2).isEmpty();
    }
}

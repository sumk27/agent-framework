package com.agentplatform.analytics;

import com.agentplatform.messaging.AgentSnapshotRecord;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AgentSnapshotRBACTest {

    @Test
    @DisplayName("ClickHouse: Ingests Agent Version Snapshots and enforces Row-Level RBAC")
    void testAgentSnapshotIngestionAndRowLevelRBAC() {
        ClickHouseRunResultConsumer consumer = new ClickHouseRunResultConsumer();

        // Snapshot 1: Finance agent (Restricted to 'finance-team')
        AgentSnapshotRecord financeSnap = new AgentSnapshotRecord(
            UUID.randomUUID().toString(),
            "default-tenant",
            "finance-tax-agent",
            "1.2.0",
            "1.1.0",
            "sha-fin-101",
            "alice",
            Instant.now(),
            "apiVersion: agentplatform.io/v1alpha1\nmetadata:\n  name: finance-tax-agent",
            "finance-team",
            List.of("finance-team", "auditors"),
            "RESTRICTED"
        );

        // Snapshot 2: Support agent (Public)
        AgentSnapshotRecord supportSnap = new AgentSnapshotRecord(
            UUID.randomUUID().toString(),
            "default-tenant",
            "customer-support-agent",
            "1.0.0",
            null,
            "sha-sup-202",
            "bob",
            Instant.now(),
            "apiVersion: agentplatform.io/v1alpha1\nmetadata:\n  name: customer-support-agent",
            "support-team",
            List.of("support-team"),
            "PUBLIC"
        );

        consumer.consumeAgentSnapshot(financeSnap);
        consumer.consumeAgentSnapshot(supportSnap);

        assertThat(consumer.getIngestedSnapshotCount()).isEqualTo(2);

        // User 1: Intern in 'engineering' (NO access to finance-team)
        UserPrincipal intern = new UserPrincipal("intern-charlie", "default-tenant", List.of("engineering"), false);
        List<AgentSnapshotRecord> internResults = consumer.querySnapshotsWithRbac("default-tenant", intern, null);

        // Intern can ONLY see the PUBLIC customer-support-agent row, NOT the finance-tax-agent row!
        assertThat(internResults).hasSize(1);
        assertThat(internResults.getFirst().agentName()).isEqualTo("customer-support-agent");

        // User 2: Auditor in 'auditors' group (allowed access to finance)
        UserPrincipal auditor = new UserPrincipal("auditor-dave", "default-tenant", List.of("auditors"), false);
        List<AgentSnapshotRecord> auditorResults = consumer.querySnapshotsWithRbac("default-tenant", auditor, null);

        // Auditor sees BOTH customer-support-agent (public) and finance-tax-agent (auditors group allowed)
        assertThat(auditorResults).hasSize(2);

        // User 3: System Administrator (sees everything)
        UserPrincipal admin = new UserPrincipal("admin-root", "default-tenant", List.of("admins"), true);
        List<AgentSnapshotRecord> adminResults = consumer.querySnapshotsWithRbac("default-tenant", admin, null);
        assertThat(adminResults).hasSize(2);
    }
}

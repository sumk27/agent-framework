package com.agentplatform.security;

import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.security.store.PostgresSecurityStore;
import com.agentplatform.security.store.RBACPolicyRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityCredentialStoreTest {

    @Test
    @DisplayName("DynamoSecurityStore: Stores and retrieves scoped credentials with TTL handling")
    void testDynamoCredentialStorage() {
        DynamoSecurityStore store = new DynamoSecurityStore();

        CredentialRecord cred = new CredentialRecord(
            "tenant-alpha",
            "USER",
            "alice@company.com",
            "zendesk-mcp",
            "jwt-token-xyz-123",
            "BEARER",
            Instant.now().plus(1, ChronoUnit.HOURS),
            Map.of("role", "tier-1-agent")
        );

        store.saveCredential(cred);

        Optional<CredentialRecord> retrieved = store.getCredential("tenant-alpha", "USER", "alice@company.com", "zendesk-mcp");
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().secretValue()).isEqualTo("jwt-token-xyz-123");
        assertThat(retrieved.get().scopeType()).isEqualTo("USER");

        // Expired credential should return empty
        CredentialRecord expiredCred = new CredentialRecord(
            "tenant-alpha",
            "GROUP",
            "support-leads",
            "slack-mcp",
            "slack-token-expired",
            "BEARER",
            Instant.now().minus(5, ChronoUnit.MINUTES),
            Map.of()
        );
        store.saveCredential(expiredCred);

        Optional<CredentialRecord> expiredRetrieved = store.getCredential("tenant-alpha", "GROUP", "support-leads", "slack-mcp");
        assertThat(expiredRetrieved).isEmpty();
    }

    @Test
    @DisplayName("DynamoSecurityStore: Manages RBAC policies independently from execution data")
    void testDynamoRBACPolicyStorage() {
        DynamoSecurityStore store = new DynamoSecurityStore();

        RBACPolicyRecord policy = new RBACPolicyRecord(
            "tenant-alpha",
            "GROUP",
            "finance-team",
            Set.of("AGENT_DEPLOYER", "AGENT_TESTER"),
            Set.of("agents:read", "agents:promote", "tools:execute"),
            Instant.now()
        );

        store.savePolicy(policy);

        Optional<RBACPolicyRecord> retrieved = store.getPolicy("tenant-alpha", "GROUP", "finance-team");
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().roles()).contains("AGENT_DEPLOYER", "AGENT_TESTER");
        assertThat(retrieved.get().permissions()).contains("agents:promote");

        assertThat(store.listPolicies("tenant-alpha")).hasSize(1);
    }

    @Test
    @DisplayName("PostgresSecurityStore: Exposes valid PostgreSQL DDL schema definition")
    void testPostgresSchemaDefinition() {
        PostgresSecurityStore pgStore = new PostgresSecurityStore();
        assertThat(PostgresSecurityStore.DDL_SCHEMA)
            .contains("CREATE TABLE IF NOT EXISTS security_credentials")
            .contains("tenant_id VARCHAR(64) NOT NULL")
            .contains("PRIMARY KEY (tenant_id, scope_type, scope_id, service_name)");
    }
}

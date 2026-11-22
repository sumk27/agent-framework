package com.agentplatform.repository;

import com.agentplatform.cluster.DynamoDbClusterConfigStore;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.security.store.CredentialRecord;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.security.store.SecurityCredentialStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AwsPersistenceTest {

    @Test
    @DisplayName("DynamoDbClusterConfigStore supports single-flight CAS and prefix queries")
    void testDynamoClusterConfigStore() {
        DynamoDbClusterConfigStore store = new DynamoDbClusterConfigStore();

        // Initial write via CAS
        boolean initialCas = store.compareAndSet("lock:cron:agent-1", null, "node-101");
        assertThat(initialCas).isTrue();

        // Second conflicting CAS must fail
        boolean conflictCas = store.compareAndSet("lock:cron:agent-1", null, "node-102");
        assertThat(conflictCas).isFalse();

        // Successful update CAS with expected value
        boolean updateCas = store.compareAndSet("lock:cron:agent-1", "node-101", "node-103");
        assertThat(updateCas).isTrue();

        assertThat(store.get("lock:cron:agent-1")).contains("node-103");

        // Prefix query
        store.set("feature:canary:v1", "10");
        store.set("feature:canary:v2", "20");
        store.set("other:setting", "off");

        Map<String, String> prefixMatches = store.getPrefix("feature:canary:");
        assertThat(prefixMatches).hasSize(2);
        assertThat(prefixMatches).containsEntry("feature:canary:v1", "10");
        assertThat(prefixMatches).containsEntry("feature:canary:v2", "20");
    }

    @Test
    @DisplayName("S3ClaimCheckStore offloads payloads > 256KB to S3 pointers and resolves transparently")
    void testS3ClaimCheckStore() {
        S3ClaimCheckStore claimStore = new S3ClaimCheckStore();

        // Case 1: Small payload (< 256KB) stored inline
        String smallPayload = "{\"query\":\"SELECT 1\"}";
        S3ClaimCheckStore.PayloadReference smallRef = claimStore.storePayload("req-small-1", smallPayload);
        assertThat(smallRef.isClaimCheck()).isFalse();
        assertThat(smallRef.inlineContent()).isEqualTo(smallPayload);
        assertThat(claimStore.resolvePayload(smallRef)).isEqualTo(smallPayload);

        // Case 2: Large payload (> 256KB) offloaded to S3
        StringBuilder largeSb = new StringBuilder();
        for (int i = 0; i < 30000; i++) {
            largeSb.append("item_").append(i).append(": 'enterprise_data_record_payload'\n");
        }
        String largePayload = largeSb.toString();
        assertThat(largePayload.length()).isGreaterThan(S3ClaimCheckStore.THRESHOLD_BYTES);

        S3ClaimCheckStore.PayloadReference largeRef = claimStore.storePayload("req-large-1", largePayload);
        assertThat(largeRef.isClaimCheck()).isTrue();
        assertThat(largeRef.s3Uri()).startsWith("s3://agent-platform-payloads/req-large-1.json");
        assertThat(claimStore.resolvePayload(largeRef)).isEqualTo(largePayload);
    }

    @Test
    @DisplayName("DynamoSecurityStore stores scoped credentials and enforces TTL expiration")
    void testDynamoSecurityStore() {
        DynamoSecurityStore store = new DynamoSecurityStore();

        CredentialRecord validCred = new CredentialRecord(
            "tenant-fin", "TEAM", "billing-team", "stripe_service", "sk_live_secret", "API_KEY", Instant.now().plusSeconds(3600), Map.of("env", "prod")
        );

        CredentialRecord expiredCred = new CredentialRecord(
            "tenant-fin", "TEAM", "billing-team", "old_service", "expired_secret", "API_KEY", Instant.now().minusSeconds(10), Map.of()
        );

        store.saveCredential(validCred);
        store.saveCredential(expiredCred);

        Optional<CredentialRecord> retrievedValid = store.getCredential("tenant-fin", "TEAM", "billing-team", "stripe_service");
        assertThat(retrievedValid).isPresent();
        assertThat(retrievedValid.get().secretValue()).isEqualTo("sk_live_secret");

        // Expired credential should return empty
        Optional<CredentialRecord> retrievedExpired = store.getCredential("tenant-fin", "TEAM", "billing-team", "old_service");
        assertThat(retrievedExpired).isEmpty();
    }
}

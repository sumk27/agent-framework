package com.agentplatform.cluster;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ClusterConfigStoreTest {

    @Test
    @DisplayName("DynamoDbClusterConfigStore: Supports set, get, prefix querying, and atomic CAS")
    void testDynamoDbClusterConfigStore() {
        DynamoDbClusterConfigStore dynamoStore = new DynamoDbClusterConfigStore();

        // 1. Initial Set & Get
        dynamoStore.set("routing.canary.percentage", "15");
        assertThat(dynamoStore.get("routing.canary.percentage")).contains("15");

        // 2. Prefix query
        dynamoStore.set("routing.canary.error_threshold", "0.05");
        dynamoStore.set("storage.s3.bucket", "agent-platform-payloads");

        Map<String, String> routingConfigs = dynamoStore.getPrefix("routing.canary");
        assertThat(routingConfigs).hasSize(2);
        assertThat(routingConfigs).containsEntry("routing.canary.percentage", "15");
        assertThat(routingConfigs).containsEntry("routing.canary.error_threshold", "0.05");

        // 3. Atomic Compare-And-Set (CAS)
        // Successful CAS
        boolean casSuccess = dynamoStore.compareAndSet("routing.canary.percentage", "15", "25");
        assertThat(casSuccess).isTrue();
        assertThat(dynamoStore.get("routing.canary.percentage")).contains("25");

        // Failing CAS (stale expected value)
        boolean casFail = dynamoStore.compareAndSet("routing.canary.percentage", "15", "50");
        assertThat(casFail).isFalse();
        assertThat(dynamoStore.get("routing.canary.percentage")).contains("25");

        // 4. Delete
        dynamoStore.delete("routing.canary.percentage");
        assertThat(dynamoStore.get("routing.canary.percentage")).isEmpty();
    }

    @Test
    @DisplayName("EtcdClusterConfigStore: Supports etcd prefix namespaces and revision CAS")
    void testEtcdClusterConfigStore() {
        EtcdClusterConfigStore etcdStore = new EtcdClusterConfigStore("/agentplatform/dev/config");

        etcdStore.set("llm.circuit_breaker.active", "false");
        assertThat(etcdStore.get("llm.circuit_breaker.active")).contains("false");

        // CAS on new key (expectedValue = null)
        boolean newCas = etcdStore.compareAndSet("llm.circuit_breaker.threshold", null, "10");
        assertThat(newCas).isTrue();
        assertThat(etcdStore.get("llm.circuit_breaker.threshold")).contains("10");

        // Duplicate CAS on existing key with null expected fails
        boolean dupCas = etcdStore.compareAndSet("llm.circuit_breaker.threshold", null, "20");
        assertThat(dupCas).isFalse();

        // CAS update
        boolean updateCas = etcdStore.compareAndSet("llm.circuit_breaker.threshold", "10", "20");
        assertThat(updateCas).isTrue();
        assertThat(etcdStore.get("llm.circuit_breaker.threshold")).contains("20");
    }

    @Test
    @DisplayName("RedisClusterConfigStore: Supports Redis commands, Lua CAS, and SET NX")
    void testRedisClusterConfigStore() {
        io.lettuce.core.api.StatefulRedisConnection<String, String> conn =
            org.mockito.Mockito.mock();
        io.lettuce.core.api.sync.RedisCommands<String, String> sync =
            org.mockito.Mockito.mock();
        org.mockito.Mockito.when(conn.sync()).thenReturn(sync);

        RedisClusterConfigStore redisStore = new RedisClusterConfigStore(conn);

        // Get
        org.mockito.Mockito.when(sync.get("cluster_config:foo")).thenReturn("bar");
        assertThat(redisStore.get("foo")).contains("bar");

        // Set
        redisStore.set("foo", "baz");
        org.mockito.Mockito.verify(sync).set("cluster_config:foo", "baz");

        // CAS with null expected -> SET NX
        org.mockito.Mockito.when(sync.set(
            org.mockito.ArgumentMatchers.eq("cluster_config:newKey"),
            org.mockito.ArgumentMatchers.eq("initialVal"),
            org.mockito.ArgumentMatchers.any()
        )).thenReturn("OK");
        boolean nxSuccess = redisStore.compareAndSet("newKey", null, "initialVal");
        assertThat(nxSuccess).isTrue();

        // CAS with existing expected -> Lua eval
        org.mockito.Mockito.when(sync.eval(
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(io.lettuce.core.ScriptOutputType.INTEGER),
            org.mockito.ArgumentMatchers.any(String[].class),
            org.mockito.ArgumentMatchers.eq("initialVal"),
            org.mockito.ArgumentMatchers.eq("updatedVal")
        )).thenReturn(1L);
        boolean casSuccess = redisStore.compareAndSet("newKey", "initialVal", "updatedVal");
        assertThat(casSuccess).isTrue();

        // Delete
        redisStore.delete("foo");
        org.mockito.Mockito.verify(sync).del("cluster_config:foo");
    }
}

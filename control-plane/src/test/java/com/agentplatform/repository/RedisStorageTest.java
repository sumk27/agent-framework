package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.spec.model.StepDef;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RedisStorageTest {

    @Test
    @DisplayName("RedisStorage indexes agent in Redis Set and retrieves specs across cluster nodes")
    void testRedisStorageSpecIndexing() throws Exception {
        StatefulRedisConnection<String, String> connection = Mockito.mock();
        RedisCommands<String, String> sync = Mockito.mock();
        Mockito.when(connection.sync()).thenReturn(sync);

        RedisStorage storage = new RedisStorage(connection);

        AgentSpec spec = AgentSpec.builder(new MetadataDef("refund-agent", "1.0.0", null, "prod", "finance", "Handles automated refunds", List.of()))
            .modelClasses(Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)))
            .steps(List.of(
                StepDef.builder("step1")
                    .modelClass("FAST_CHEAP")
                    .systemPrompt("Verify transaction")
                    .build()
            ))
            .build();

        // Save spec
        storage.saveSpec("tenant-alpha", spec);

        // Verify it was added to the spec set for tenant-alpha
        Mockito.verify(sync).sadd("storage:spec_agents:tenant-alpha", "refund-agent");
        Mockito.verify(sync).set(Mockito.eq("storage:spec:tenant-alpha:refund-agent:1.0.0"), Mockito.anyString());
        Mockito.verify(sync).rpush("storage:spec_versions:tenant-alpha:refund-agent", "1.0.0");

        // Mock listAllSpecs reading from Redis Set
        Mockito.when(sync.smembers("storage:spec_agents:tenant-alpha")).thenReturn(Set.of("refund-agent"));
        Mockito.when(sync.lrange("storage:spec_versions:tenant-alpha:refund-agent", -1, -1)).thenReturn(List.of("1.0.0"));

        String yaml = com.agentplatform.spec.parser.SpecParser.toYaml(spec);
        Mockito.when(sync.get("storage:spec:tenant-alpha:refund-agent:1.0.0")).thenReturn(yaml);

        List<AgentSpec> allSpecs = storage.listAllSpecs("tenant-alpha");
        assertThat(allSpecs).hasSize(1);
        assertThat(allSpecs.get(0).metadata().name()).isEqualTo("refund-agent");

        // Verify active by environment
        List<AgentSpec> prodSpecs = storage.listActiveByEnvironment("tenant-alpha", "prod");
        assertThat(prodSpecs).hasSize(1);
        assertThat(prodSpecs.get(0).metadata().name()).isEqualTo("refund-agent");

        List<AgentSpec> devSpecs = storage.listActiveByEnvironment("tenant-alpha", "dev");
        assertThat(devSpecs).isEmpty();
    }
}

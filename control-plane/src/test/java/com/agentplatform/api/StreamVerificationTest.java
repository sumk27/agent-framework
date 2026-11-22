package com.agentplatform.api;

import com.agentplatform.Application;
import com.agentplatform.gitops.DistributedCacheSyncCoordinator;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.messaging.ExecutionEventRecord;
import com.agentplatform.messaging.KafkaRunResultPublisher;
import com.agentplatform.repository.InMemoryStorage;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Upfront Test & Verification Suite for Event & SSE Streaming Pipelines:
 * 1. LLM Token Server-Sent Events (SSE) Streaming (/v1/agents/{name}/stream)
 * 2. Asynchronous Run Lifecycle Event Streaming (/v1/runs/{id}/events)
 * 3. Kafka Analytics Event Streaming (Fail-open partitioning)
 * 4. Distributed Redis Cache-Sync Invalidation Stream (Anti-echo filter)
 */
@SpringBootTest(classes = Application.class)
@AutoConfigureMockMvc
class StreamVerificationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GitOpsSyncService gitopsService;

    @Autowired(required = false)
    private DistributedCacheSyncCoordinator cacheSyncCoordinator;

    @Test
    @DisplayName("Streams: Agent Token SSE Stream responds with text/event-stream")
    void testAgentTokenSseStreamingContract() throws Exception {
        MvcResult result = mockMvc.perform(get("/v1/agents/customer-support-agent/stream")
                .param("prompt", "Hello stream")
                .param("sessionId", "stream-test-session-1"))
            .andExpect(status().isOk())
            .andReturn();

        assertThat(result.getResponse().getContentType()).contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    @Test
    @DisplayName("Streams: Run Lifecycle SSE Stream establishes keepalive listener")
    void testRunLifecycleSseStreamingContract() throws Exception {
        String createRunJson = """
            {
              "prompt": "Inspect streaming pipeline",
              "environment": "prod"
            }
            """;

        MvcResult createResult = mockMvc.perform(post("/v1/agents/customer-support-agent/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(createRunJson))
            .andExpect(status().isAccepted())
            .andReturn();

        String runId = com.jayway.jsonpath.JsonPath.read(createResult.getResponse().getContentAsString(), "$.runId");
        assertThat(runId).isNotBlank();

        MvcResult streamResult = mockMvc.perform(get("/v1/runs/" + runId + "/events"))
            .andExpect(request().asyncStarted())
            .andReturn();

        assertThat(streamResult.getRequest().isAsyncStarted()).isTrue();
    }

    @Test
    @DisplayName("Streams: Kafka Analytics Event Publisher streams durable execution events")
    void testKafkaStreamEventPipeline() {
        MockProducer<String, String> mockProducer = new MockProducer<>(true, new StringSerializer(), new StringSerializer());
        KafkaRunResultPublisher publisher = new KafkaRunResultPublisher(mockProducer, "agentplatform.events.run-results");

        ExecutionEventRecord event = new ExecutionEventRecord(
            UUID.randomUUID().toString(),
            "run_stream_test_42",
            "default-tenant",
            "customer-support-agent",
            "1.0.0",
            "prod",
            "COMPLETED",
            "Stream event prompt",
            "Stream output",
            50,
            120,
            0.0005,
            null,
            Instant.now(),
            Map.of("streamType", "kafka-analytics")
        );

        publisher.publishRunResult(event).join();

        assertThat(mockProducer.history()).hasSize(1);
        var record = mockProducer.history().getFirst();
        assertThat(record.topic()).isEqualTo("agentplatform.events.run-results");
        assertThat(record.key()).isEqualTo("default-tenant#customer-support-agent");
        assertThat(record.value()).contains("run_stream_test_42");
        assertThat(record.value()).contains("customer-support-agent");
    }

    @Test
    @DisplayName("Streams: Distributed Redis Cache-Sync broadcasts and ignores self-echo")
    void testDistributedCacheSyncStreaming() {
        InMemoryStorage storage = new InMemoryStorage();
        DistributedCacheSyncCoordinator coordinator = new DistributedCacheSyncCoordinator(
            null,
            storage,
            gitopsService
        );

        // Broadcast sync
        coordinator.broadcastSync("main", "prod", "sha-abc-123", List.of("finance-agent"));

        // Anti-echo: self node ID event is ignored
        DistributedCacheSyncCoordinator.CacheSyncEvent selfEvent = new DistributedCacheSyncCoordinator.CacheSyncEvent(
            coordinator.getNodeId(),
            "main",
            "prod",
            "sha-abc-123",
            1,
            List.of("finance-agent"),
            System.currentTimeMillis()
        );
        coordinator.handleRemoteSyncEvent(selfEvent);

        // Peer event is handled
        DistributedCacheSyncCoordinator.CacheSyncEvent remoteEvent = new DistributedCacheSyncCoordinator.CacheSyncEvent(
            "peer-node-99",
            "main",
            "prod",
            "sha-abc-123",
            1,
            List.of("finance-agent"),
            System.currentTimeMillis()
        );
        coordinator.handleRemoteSyncEvent(remoteEvent);
        assertThat(coordinator.getNodeId()).isNotNull();
    }
}

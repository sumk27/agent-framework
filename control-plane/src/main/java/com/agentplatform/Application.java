package com.agentplatform;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.cluster.DynamoDbClusterConfigStore;
import com.agentplatform.cluster.RedisClientProvider;
import com.agentplatform.cluster.RedisClusterConfigStore;
import com.agentplatform.ephemeral.EphemeralStateStore;
import com.agentplatform.ephemeral.InMemoryEphemeralStateStore;
import com.agentplatform.ephemeral.RedisEphemeralStateStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.InMemoryRunResultPublisher;
import com.agentplatform.messaging.KafkaRunResultPublisher;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.PlatformStorage;
import com.agentplatform.repository.RedisStorage;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.security.store.SecurityCredentialStore;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Properties;

@SpringBootApplication
public class Application {

    private static final Logger log = LoggerFactory.getLogger(Application.class);

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    public RedisClientProvider redisClientProvider(
        @Value("${agentplatform.ephemeral.redis-uri:redis://localhost:6379}") String redisUri
    ) {
        try {
            RedisClient client = RedisClient.create(redisUri);
            client.setOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(1200)).build())
                .build());
            StatefulRedisConnection<String, String> connection = client.connect();
            String pong = connection.sync().ping();
            if ("PONG".equalsIgnoreCase(pong)) {
                log.info("Successfully connected to distributed Redis at {}", redisUri);
                return new RedisClientProvider(connection);
            }
        } catch (Exception e) {
            log.info("Redis unreachable at ({}) - falling back to in-memory local state", redisUri);
        }
        return new RedisClientProvider(null);
    }

    @Bean
    public ClusterConfigStore clusterConfigStore(RedisClientProvider redisProvider) {
        if (redisProvider.isConnected()) {
            return new RedisClusterConfigStore(redisProvider.connection());
        }
        return new DynamoDbClusterConfigStore();
    }

    @Bean
    public GitOpsSyncService gitOpsSyncService(ClusterConfigStore configStore) {
        return new GitOpsSyncService(configStore, null, "default-tenant");
    }

    @Bean
    public EphemeralStateStore ephemeralStateStore(RedisClientProvider redisProvider) {
        if (redisProvider.isConnected()) {
            return new RedisEphemeralStateStore(redisProvider.connection());
        }
        return new InMemoryEphemeralStateStore();
    }

    @Bean
    public SessionRouter sessionRouter(EphemeralStateStore ephemeralStore) {
        return new SessionRouter(ephemeralStore);
    }

    @Bean
    public PlatformStorage platformStorage(RedisClientProvider redisProvider) {
        if (redisProvider.isConnected()) {
            return new RedisStorage(redisProvider.connection());
        }
        return new InMemoryStorage();
    }

    @Bean
    public RunResultPublisher runResultPublisher(
        @Value("${agentplatform.messaging.kafka-bootstrap-servers:localhost:9092}") String bootstrapServers,
        @Value("${agentplatform.messaging.topic:agent-run-results-v1}") String topic,
        Environment env
    ) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster) {
            try {
                Properties props = new Properties();
                props.put("bootstrap.servers", bootstrapServers);
                props.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
                props.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
                props.put("acks", "1");
                props.put("retries", 3);
                org.apache.kafka.clients.producer.KafkaProducer<String, String> producer =
                    new org.apache.kafka.clients.producer.KafkaProducer<>(props);
                log.info("Successfully connected to Apache Kafka broker at {}", bootstrapServers);
                return new KafkaRunResultPublisher(producer, topic);
            } catch (Exception e) {
                log.warn("Failed to connect to Kafka at {} - falling back to in-memory publisher: {}", bootstrapServers, e.getMessage());
            }
        }
        return new InMemoryRunResultPublisher();
    }

    @Bean
    public SecurityCredentialStore securityCredentialStore() {
        return new DynamoSecurityStore();
    }

    @Bean
    public OpenTelemetryGenAIService openTelemetryGenAIService() {
        return new OpenTelemetryGenAIService();
    }

    @Bean
    public com.agentplatform.rag.retrieval.VectorStore vectorStore() {
        return new com.agentplatform.rag.retrieval.InMemoryVectorStore();
    }

    @Bean
    public com.agentplatform.rag.retrieval.LexicalStore lexicalStore() {
        return new com.agentplatform.rag.retrieval.InMemoryLexicalStore();
    }

    @Bean
    public com.agentplatform.rag.pipeline.DeltaStateStore deltaStateStore() {
        return new com.agentplatform.rag.pipeline.InMemoryDeltaStateStore();
    }

    @Bean
    public com.agentplatform.rag.retrieval.HybridRAGSearchEngine hybridRAGSearchEngine(
        com.agentplatform.rag.retrieval.VectorStore vectorStore,
        com.agentplatform.rag.retrieval.LexicalStore lexicalStore
    ) {
        return new com.agentplatform.rag.retrieval.HybridRAGSearchEngine(vectorStore, lexicalStore);
    }

    @Bean
    public com.agentplatform.orchestration.hooks.HookExecutionEngine hookExecutionEngine() {
        return new com.agentplatform.orchestration.hooks.HookExecutionEngine();
    }
}

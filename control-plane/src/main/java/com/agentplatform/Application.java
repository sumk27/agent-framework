package com.agentplatform;

import com.agentplatform.analytics.ClickHouseRunResultConsumer;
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
import com.agentplatform.messaging.sink.AgentOutputSinkService;
import com.agentplatform.messaging.trigger.EventIngressService;
import com.agentplatform.skills.registry.SkillRegistry;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.PlatformStorage;
import com.agentplatform.repository.RedisStorage;
import com.agentplatform.repository.claimcheck.S3ClaimCheckStore;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.security.store.SecurityCredentialStore;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import com.agentplatform.gitops.TenantGitRepoRegistry;
import com.agentplatform.gitops.MultiTenantGitOpsService;
import com.agentplatform.gitops.GitAgentSyncService;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.agentplatform.config.PlatformProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sns.SnsClient;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Properties;

@SpringBootApplication
@EnableConfigurationProperties(PlatformProperties.class)
public class Application {

    private static final Logger log = LoggerFactory.getLogger(Application.class);

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    public RedisClientProvider redisClientProvider(
            @Value("${agentplatform.ephemeral.redis-uri:redis://localhost:6379}") String redisUri) {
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
    public @Nullable DynamoDbClient dynamoDbClient(
            @Value("${agentplatform.security.dynamodb-endpoint:}") String endpoint,
            @Value("${aws.region:us-east-1}") String region,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster || (endpoint != null && !endpoint.isBlank())) {
            try {
                var builder = DynamoDbClient.builder()
                        .region(Region.of(region));
                if (endpoint != null && !endpoint.isBlank()) {
                    builder.endpointOverride(URI.create(endpoint));
                    builder.credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("localKey", "localSecret")));
                }
                return builder.build();
            } catch (Exception e) {
                log.info("DynamoDB client init failed ({}), falling back to in-memory: {}", endpoint, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public @Nullable S3Client s3Client(
            @Value("${agentplatform.storage.s3-endpoint:}") String endpoint,
            @Value("${aws.region:us-east-1}") String region,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster || (endpoint != null && !endpoint.isBlank())) {
            try {
                var builder = S3Client.builder()
                        .region(Region.of(region));
                if (endpoint != null && !endpoint.isBlank()) {
                    builder.endpointOverride(URI.create(endpoint));
                    builder.forcePathStyle(true);
                    builder.credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("localKey", "localSecret")));
                }
                return builder.build();
            } catch (Exception e) {
                log.info("S3 client init failed ({}), falling back to local claim check: {}", endpoint, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public S3ClaimCheckStore s3ClaimCheckStore(@Nullable S3Client s3Client) {
        return new S3ClaimCheckStore(s3Client);
    }

    @Bean
    public @Nullable SqsClient sqsClient(
            @Value("${agentplatform.messaging.sqs-endpoint:}") String endpoint,
            @Value("${aws.region:us-east-1}") String region,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster || (endpoint != null && !endpoint.isBlank())) {
            try {
                var builder = SqsClient.builder()
                        .region(Region.of(region));
                if (endpoint != null && !endpoint.isBlank()) {
                    builder.endpointOverride(URI.create(endpoint));
                    builder.credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("localKey", "localSecret")));
                }
                return builder.build();
            } catch (Exception e) {
                log.info("SQS client init failed ({}), falling back to simulated queue: {}", endpoint, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public @Nullable SnsClient snsClient(
            @Value("${agentplatform.messaging.sns-endpoint:}") String endpoint,
            @Value("${aws.region:us-east-1}") String region,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster || (endpoint != null && !endpoint.isBlank())) {
            try {
                var builder = SnsClient.builder()
                        .region(Region.of(region));
                if (endpoint != null && !endpoint.isBlank()) {
                    builder.endpointOverride(URI.create(endpoint));
                    builder.credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("localKey", "localSecret")));
                }
                return builder.build();
            } catch (Exception e) {
                log.info("SNS client init failed ({}), falling back to simulated topic: {}", endpoint, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public ClusterConfigStore clusterConfigStore(
            RedisClientProvider redisProvider,
            @Nullable DynamoDbClient dynamoDbClient) {
        if (redisProvider.isConnected()) {
            return new RedisClusterConfigStore(redisProvider.connection());
        }
        return new DynamoDbClusterConfigStore(dynamoDbClient);
    }

    @Bean
    public com.agentplatform.lifecycle.VerificationGate verificationGate() {
        return new com.agentplatform.lifecycle.VerificationGate();
    }

    @Bean
    public GitOpsSyncService gitOpsSyncService(
            ClusterConfigStore configStore,
            com.agentplatform.lifecycle.VerificationGate verificationGate,
            com.agentplatform.security.sast.AgentSASTAnalyzer sastAnalyzer) {
        return new GitOpsSyncService(configStore, null, verificationGate, sastAnalyzer, "default-tenant");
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
    public @Nullable Producer<String, String> kafkaProducer(
            @Value("${agentplatform.messaging.kafka-bootstrap-servers:localhost:9092}") String bootstrapServers,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster) {
            try {
                Properties props = new Properties();
                props.put("bootstrap.servers", bootstrapServers);
                props.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
                props.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
                props.put("acks", "1");
                props.put("retries", 3);
                var producer = new KafkaProducer<String, String>(props);
                log.info("Successfully connected to Apache Kafka broker at {}", bootstrapServers);
                return producer;
            } catch (Exception e) {
                log.warn("Failed to connect to Kafka at {}: {}", bootstrapServers, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public @Nullable Consumer<String, String> kafkaConsumer(
            @Value("${agentplatform.messaging.kafka-bootstrap-servers:localhost:9092}") String bootstrapServers,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster) {
            try {
                Properties props = new Properties();
                props.put("bootstrap.servers", bootstrapServers);
                props.put("group.id", "agent-framework-ingress");
                props.put("key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
                props.put("value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
                props.put("auto.offset.reset", "latest");
                props.put("enable.auto.commit", "true");
                var consumer = new KafkaConsumer<String, String>(props);
                log.info("Successfully connected Kafka consumer to broker at {}", bootstrapServers);
                return consumer;
            } catch (Exception e) {
                log.warn("Failed to connect Kafka consumer at {}: {}", bootstrapServers, e.getMessage());
            }
        }
        return null;
    }

    @Bean
    public RunResultPublisher runResultPublisher(
            @Nullable Producer<String, String> kafkaProducer,
            @Value("${agentplatform.messaging.topic:agent-run-results-v1}") String topic) {
        if (kafkaProducer != null) {
            return new KafkaRunResultPublisher(kafkaProducer, topic);
        }
        return new InMemoryRunResultPublisher();
    }

    @Bean
    public AgentOutputSinkService agentOutputSinkService(
            @Nullable Producer<String, String> kafkaProducer,
            @Nullable SqsClient sqsClient,
            @Nullable SnsClient snsClient) {
        return new AgentOutputSinkService(
                new com.fasterxml.jackson.databind.ObjectMapper(), kafkaProducer, sqsClient, snsClient);
    }

    @Bean
    public EventIngressService eventIngressService(
            PlatformStorage storage,
            GitOpsSyncService gitopsService,
            @org.springframework.context.annotation.Lazy com.agentplatform.api.RunLifecycleController runController,
            ClusterConfigStore configStore,
            @Nullable SqsClient sqsClient) {
        return new EventIngressService(
                storage, gitopsService,
                (agentName, prompt, input) -> {
                    var resp = runController.createAsyncRun(
                            agentName,
                            new com.agentplatform.api.RunLifecycleController.CreateRunRequest(
                                    prompt, input, null, "prod", "event-ingress", null));
                    var body = resp.getBody();
                    return new com.agentplatform.messaging.trigger.AgentRunLauncher.RunLaunchResult(
                            resp.getStatusCode().is2xxSuccessful(),
                            body != null ? body.runId() : null,
                            null);
                },
                configStore,
                new com.fasterxml.jackson.databind.ObjectMapper(), sqsClient);
    }

    @Bean
    public com.agentplatform.messaging.trigger.ContinuousEventIngressDaemon continuousEventIngressDaemon(
            com.agentplatform.messaging.trigger.EventIngressService eventIngressService,
            PlatformProperties properties,
            @Nullable SqsClient sqsClient,
            @Nullable Consumer<String, String> kafkaConsumer) {
        return new com.agentplatform.messaging.trigger.ContinuousEventIngressDaemon(
                eventIngressService, properties, sqsClient, java.util.List.of(),
                kafkaConsumer, java.util.List.of("agent.triggers", "orders.incoming"));
    }

    @Bean
    public com.agentplatform.skills.registry.SkillRegistry skillRegistry(
            @Value("${agentplatform.skills.path:./skills}") String skillsPath,
            @Value("${agentplatform.skills.auto-scan:true}") boolean autoScan) {
        var registry = new com.agentplatform.skills.registry.SkillRegistry();
        if (autoScan) {
            try {
                java.nio.file.Path path = java.nio.file.Path.of(skillsPath);
                if (java.nio.file.Files.exists(path)) {
                    int loaded = registry.loadFromDirectory(path);
                    log.info("Auto-discovered and registered {} skills from path: {}", loaded, skillsPath);
                } else {
                    log.info("Skills directory not found at ({}) - running with standard built-in skills", skillsPath);
                }
            } catch (Exception e) {
                log.warn("Failed to auto-scan skills directory at {}: {}", skillsPath, e.getMessage());
            }
        }
        return registry;
    }

    @Bean
    public com.agentplatform.skills.compiler.SkillAgentCompiler skillAgentCompiler() {
        return new com.agentplatform.skills.compiler.SkillAgentCompiler();
    }

    @Bean
    public com.agentplatform.security.secrets.KmsEnvelopeEncryptor kmsEnvelopeEncryptor() {
        return new com.agentplatform.security.secrets.KmsEnvelopeEncryptor();
    }

    @Bean
    public SecurityCredentialStore securityCredentialStore(
            @Nullable DynamoDbClient dynamoDbClient,
            com.agentplatform.security.secrets.KmsEnvelopeEncryptor encryptor) {
        return new DynamoSecurityStore(dynamoDbClient, "agent_security_store", encryptor);
    }

    @Bean
    public com.agentplatform.security.secrets.SecretManager secretManager(
            java.util.List<com.agentplatform.security.secrets.SecretProvider> providers,
            SecurityCredentialStore credentialStore) {
        return new com.agentplatform.security.secrets.SecretManager(providers, credentialStore);
    }

    @Bean
    public ClickHouseRunResultConsumer clickHouseRunResultConsumer(
            @Value("${agentplatform.analytics.clickhouse-url:http://localhost:8123}") String clickhouseUrl,
            @Value("${agentplatform.analytics.table:agent_execution_metrics}") String table) {
        return new ClickHouseRunResultConsumer(clickhouseUrl, table, 50);
    }

    @Bean
    public OpenTelemetryGenAIService openTelemetryGenAIService() {
        return new OpenTelemetryGenAIService();
    }

    @Bean
    public com.agentplatform.rag.retrieval.VectorStore vectorStore(
            @Value("${agentplatform.rag.qdrant-url:http://localhost:6333}") String qdrantUrl,
            @Value("${agentplatform.rag.collection:agent_knowledge_base}") String collection,
            Environment env) {
        boolean isCluster = Arrays.asList(env.getActiveProfiles()).contains("cluster");
        if (isCluster) {
            return new com.agentplatform.rag.retrieval.QdrantVectorStore(qdrantUrl, collection, 64);
        }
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
            com.agentplatform.rag.retrieval.LexicalStore lexicalStore) {
        return new com.agentplatform.rag.retrieval.HybridRAGSearchEngine(vectorStore, lexicalStore);
    }

    @Bean
    public com.agentplatform.orchestration.hooks.HookExecutionEngine hookExecutionEngine() {
        return new com.agentplatform.orchestration.hooks.HookExecutionEngine();
    }

    @Bean
    public com.agentplatform.llm.LLMProviderService llmProviderService(
            com.agentplatform.security.secrets.SecretManager secretManager,
            com.agentplatform.llm.cache.CacheGovernor cacheGovernor) {
        return new com.agentplatform.llm.DefaultLLMProviderService(
                System.getenv().getOrDefault("OPENAI_BASE_URL", "https://api.openai.com/v1"),
                System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://host.docker.internal:11434/v1"),
                System.getenv().getOrDefault("LITELLM_BASE_URL", "http://litellm:4000/v1"),
                secretManager,
                cacheGovernor);
    }

    @Bean
    public com.agentplatform.security.sast.AgentSASTAnalyzer agentSASTAnalyzer() {
        return new com.agentplatform.security.sast.AgentSASTAnalyzer();
    }

    @Bean
    public com.agentplatform.orchestration.activity.RemoteWorkerClient remoteWorkerClient() {
        return new com.agentplatform.orchestration.activity.RemoteWorkerClient();
    }

    @Bean
    public com.agentplatform.memory.AgentMemoryStore agentMemoryStore(RedisClientProvider redisProvider) {
        if (redisProvider.isConnected()) {
            return new com.agentplatform.memory.RedisAgentMemoryStore(redisProvider.connection());
        }
        return new com.agentplatform.memory.InMemoryAgentMemoryStore();
    }

    @Bean
    public com.agentplatform.memory.MemoryRBACService memoryRBACService() {
        return new com.agentplatform.memory.MemoryRBACService();
    }

    @Bean
    public com.agentplatform.orchestration.codemode.CodeModeExecutionEngine codeModeExecutionEngine(
            com.agentplatform.orchestration.activity.RemoteWorkerClient workerClient,
            @Value("${agentplatform.worker.endpoints:http://localhost:8000}") String workerEndpoints,
            com.agentplatform.llm.LLMProviderService llmService,
            com.agentplatform.orchestration.hooks.HookExecutionEngine hookEngine,
            com.agentplatform.memory.AgentMemoryStore memoryStore,
            com.agentplatform.memory.MemoryRBACService memoryRBAC) {
        String primaryWorker = workerEndpoints.split(",")[0].trim();
        return new com.agentplatform.orchestration.codemode.CodeModeExecutionEngine(
                workerClient, primaryWorker, llmService, hookEngine, null, memoryStore, memoryRBAC);
    }

    @Bean
    public com.agentplatform.builder.CodeBuilderService codeBuilderService(
            com.agentplatform.llm.LLMProviderService llmService,
            com.agentplatform.security.sast.AgentSASTAnalyzer sastAnalyzer,
            com.agentplatform.orchestration.activity.RemoteWorkerClient workerClient,
            @Value("${agentplatform.worker.endpoints:http://localhost:8000}") String workerEndpoints) {
        String primary = workerEndpoints.split(",")[0].trim();
        return new com.agentplatform.builder.CodeBuilderService(llmService, sastAnalyzer, workerClient, primary);
    }

    @Bean
    public com.agentplatform.scheduler.AgentSchedulerService agentSchedulerService(
            com.agentplatform.repository.PlatformStorage storage,
            com.agentplatform.lifecycle.GitOpsSyncService gitopsService,
            com.agentplatform.cluster.ClusterConfigStore configStore,
            com.agentplatform.orchestration.workflow.TemporalClientProvider temporalProvider) {
        return new com.agentplatform.scheduler.AgentSchedulerService(storage, gitopsService, configStore, storage,
                temporalProvider);
    }

    @Bean
    public com.agentplatform.security.rbac.HierarchicalRbacEvaluator hierarchicalRbacEvaluator() {
        return new com.agentplatform.security.rbac.HierarchicalRbacEvaluator();
    }

    @Bean
    public com.agentplatform.security.resource.ResourceRegistry resourceRegistry(
            com.agentplatform.cluster.ClusterConfigStore configStore) {
        return new com.agentplatform.security.resource.ClusterConfigResourceRegistry(configStore);
    }

    @Bean
    public com.agentplatform.mcp.registry.MCPRegistryService mcpRegistryService(
            com.agentplatform.security.resource.ResourceRegistry resourceRegistry,
            com.agentplatform.security.rbac.HierarchicalRbacEvaluator rbacEvaluator,
            com.agentplatform.security.store.SecurityCredentialStore credentialStore,
            com.agentplatform.security.tokenbroker.TokenBroker tokenBroker) {
        return new com.agentplatform.mcp.registry.MCPRegistryService(resourceRegistry, rbacEvaluator, credentialStore,
                tokenBroker);
    }

    @Bean
    public com.agentplatform.rag.registry.VectorDBRegistryService vectorDBRegistryService(
            com.agentplatform.security.resource.ResourceRegistry resourceRegistry,
            com.agentplatform.security.rbac.HierarchicalRbacEvaluator rbacEvaluator) {
        return new com.agentplatform.rag.registry.VectorDBRegistryService(resourceRegistry, rbacEvaluator);
    }

    @Bean
    public TenantGitRepoRegistry tenantGitRepoRegistry(ClusterConfigStore configStore) {
        return new TenantGitRepoRegistry(configStore);
    }

    @Bean
    public MultiTenantGitOpsService multiTenantGitOpsService(
            TenantGitRepoRegistry repoRegistry,
            GitOpsSyncService gitopsService,
            PlatformStorage storage,
            com.agentplatform.security.sast.AgentSASTAnalyzer sastAnalyzer) {
        return new MultiTenantGitOpsService(repoRegistry, gitopsService, storage, sastAnalyzer);
    }

    @Bean
    public com.agentplatform.gitops.DistributedCacheSyncCoordinator distributedCacheSyncCoordinator(
            RedisClientProvider redisProvider,
            PlatformStorage storage,
            GitOpsSyncService gitopsService) {
        return new com.agentplatform.gitops.DistributedCacheSyncCoordinator(redisProvider, storage, gitopsService);
    }

    @Bean
    public com.agentplatform.gitops.GitPromotionAuditService gitPromotionAuditService() {
        return new com.agentplatform.gitops.GitPromotionAuditService();
    }

    @Bean
    public com.agentplatform.gitops.PromotionApprovalService promotionApprovalService(
            ClusterConfigStore configStore,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new com.agentplatform.gitops.PromotionApprovalService(configStore, objectMapper);
    }

    @Bean
    public com.agentplatform.notification.NotificationRegistry notificationRegistry(
            ClusterConfigStore configStore,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        com.agentplatform.notification.NotificationRegistry registry = new com.agentplatform.notification.NotificationRegistry(
                configStore, objectMapper);
        if (registry.getChannel("default-tenant", "platform-default-webhook").isEmpty()) {
            registry.registerChannel(new com.agentplatform.notification.NotificationChannelDef(
                    "chan_platform_default",
                    "platform-default-webhook",
                    "default-tenant",
                    com.agentplatform.notification.NotificationChannelDef.ChannelType.WEBHOOK,
                    "http://localhost:8080/v1/notifications/sink",
                    null,
                    true,
                    java.util.List.of(),
                    java.util.Map.of(),
                    true,
                    java.time.Instant.now()));
        }
        return registry;
    }

    @Bean
    public com.agentplatform.notification.EnterpriseNotificationService enterpriseNotificationService(
            com.agentplatform.notification.NotificationRegistry registry,
            java.util.List<com.agentplatform.notification.NotificationChannelProvider> providers) {
        return new com.agentplatform.notification.EnterpriseNotificationService(registry, providers);
    }

    @Bean
    public GitAgentSyncService gitAgentSyncService(
            PlatformStorage storage,
            GitOpsSyncService gitopsService,
            com.agentplatform.security.sast.AgentSASTAnalyzer sastAnalyzer,
            @Value("${agentplatform.git.agents-path:agents}") String agentsPath,
            @Value("${agentplatform.git.dev-branch:dev}") String devBranch,
            @Value("${agentplatform.git.prod-branch:main}") String prodBranch,
            com.agentplatform.gitops.DistributedCacheSyncCoordinator syncCoordinator) {
        return new GitAgentSyncService(storage, gitopsService, sastAnalyzer, agentsPath, devBranch, prodBranch,
                syncCoordinator);
    }

    @Bean
    public com.agentplatform.security.tokenbroker.TokenBroker tokenBroker() {
        return new com.agentplatform.security.tokenbroker.TokenBroker();
    }

    @Bean
    public com.agentplatform.orchestration.activity.PythonWorkerActivity pythonWorkerActivity(
            @Value("${agentplatform.worker.endpoints:http://localhost:8000}") String workerEndpoints,
            com.agentplatform.orchestration.activity.RemoteWorkerClient workerClient,
            com.agentplatform.llm.LLMProviderService llmService,
            com.agentplatform.security.tokenbroker.TokenBroker tokenBroker,
            com.agentplatform.repository.PlatformStorage storage,
            @Nullable SkillRegistry skillRegistry) {
        String primaryWorker = workerEndpoints.split(",")[0].trim();
        return new com.agentplatform.orchestration.activity.PythonWorkerActivityImpl(
                workerClient, primaryWorker, llmService, tokenBroker, storage, null, skillRegistry);
    }

    @Bean
    public com.agentplatform.orchestration.workflow.TemporalClientProvider temporalClientProvider(
            @Value("${agentplatform.orchestration.temporal-target:localhost:7233}") String temporalTarget,
            com.agentplatform.orchestration.activity.PythonWorkerActivity activity) {
        return com.agentplatform.orchestration.workflow.TemporalClientProvider.create(temporalTarget, activity);
    }

    @Bean
    public com.agentplatform.security.auth.UserRepository userRepository() {
        return new com.agentplatform.security.auth.InMemoryUserRepository();
    }

    @Bean
    public com.agentplatform.security.auth.PlatformTokenService platformTokenService(
            PlatformProperties properties) {
        var authProps = properties.auth();
        String secret = authProps != null ? authProps.jwtSecret()
                : "default-development-jwt-signing-secret-change-in-production-32bytes";
        long exp = authProps != null ? authProps.jwtExpirationSeconds() : 86400;
        return new com.agentplatform.security.auth.PlatformTokenService(secret, exp, null);
    }

    @Bean
    public com.agentplatform.security.auth.GoogleOAuthProvider googleOAuthProvider(
            PlatformProperties properties) {
        var authProps = properties.auth();
        var googleProps = authProps != null ? authProps.google() : null;
        String clientId = googleProps != null ? googleProps.clientId() : "";
        String clientSecret = googleProps != null ? googleProps.clientSecret() : "";
        String redirectUri = googleProps != null ? googleProps.redirectUri()
                : "http://localhost:5173/auth/callback/google";
        var allowedDomains = googleProps != null ? googleProps.allowedDomains() : java.util.List.<String>of();
        var adminEmails = googleProps != null ? googleProps.adminEmails() : java.util.List.<String>of();
        var defaultGroups = googleProps != null ? googleProps.defaultGroups() : java.util.List.<String>of("operator");
        return new com.agentplatform.security.auth.GoogleOAuthProvider(
                clientId, clientSecret, redirectUri, allowedDomains, adminEmails, defaultGroups, null, null);
    }

    @Bean
    public com.agentplatform.security.auth.StaticAuthProvider staticAuthProvider(PlatformProperties properties) {
        var authProps = properties.auth();
        var staticProps = authProps != null ? authProps.staticAuth() : null;
        if (staticProps == null) {
            staticProps = com.agentplatform.config.PlatformProperties.Auth.defaultStaticAuth();
        }
        return new com.agentplatform.security.auth.StaticAuthProvider(staticProps);
    }

    @Bean
    public com.agentplatform.security.auth.IdentityProviderRegistry identityProviderRegistry(
            com.agentplatform.security.auth.GoogleOAuthProvider googleProvider,
            com.agentplatform.security.auth.StaticAuthProvider staticAuthProvider,
            PlatformProperties properties) {
        var registry = new com.agentplatform.security.auth.IdentityProviderRegistry();
        registry.registerProvider(googleProvider);
        registry.registerProvider(staticAuthProvider);

        var authProps = properties.auth();
        if (authProps != null && authProps.providers() != null) {
            for (var entry : authProps.providers().entrySet()) {
                String providerId = entry.getKey();
                var p = entry.getValue();
                registry.registerProvider(new com.agentplatform.security.auth.GenericOIDCProvider(
                        providerId,
                        providerId.toUpperCase(java.util.Locale.ROOT),
                        p.clientId(),
                        p.clientSecret(),
                        p.authorizationEndpoint(),
                        p.tokenEndpoint(),
                        p.userinfoEndpoint(),
                        p.defaultGroups(),
                        null,
                        null));
            }
        }
        return registry;
    }

    @Bean
    public com.agentplatform.security.auth.UserManagementService userManagementService(
            com.agentplatform.security.auth.UserRepository userRepository,
            com.agentplatform.security.auth.IdentityProviderRegistry providerRegistry,
            com.agentplatform.security.auth.PlatformTokenService tokenService,
            PlatformProperties properties) {
        var authProps = properties.auth();
        var googleProps = authProps != null ? authProps.google() : null;
        var adminEmails = googleProps != null ? googleProps.adminEmails()
                : java.util.List.<String>of("admin@company.com");
        var defaultGroups = googleProps != null ? googleProps.defaultGroups() : java.util.List.<String>of("operator");
        return new com.agentplatform.security.auth.UserManagementService(
                userRepository, providerRegistry, tokenService, adminEmails, defaultGroups);
    }
}
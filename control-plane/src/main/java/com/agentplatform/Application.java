package com.agentplatform;

import com.agentplatform.cluster.ClusterConfigStore;
import com.agentplatform.cluster.DynamoDbClusterConfigStore;
import com.agentplatform.ephemeral.EphemeralStateStore;
import com.agentplatform.ephemeral.InMemoryEphemeralStateStore;
import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.messaging.InMemoryRunResultPublisher;
import com.agentplatform.messaging.RunResultPublisher;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.CheckpointStore;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.security.store.DynamoSecurityStore;
import com.agentplatform.security.store.SecurityCredentialStore;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    public InMemoryStorage inMemoryStorage() {
        return new InMemoryStorage();
    }

    @Bean
    public GitOpsSyncService gitOpsSyncService() {
        return new GitOpsSyncService();
    }

    @Bean
    public EphemeralStateStore ephemeralStateStore() {
        return new InMemoryEphemeralStateStore();
    }

    @Bean
    public SessionRouter sessionRouter(EphemeralStateStore ephemeralStore) {
        return new SessionRouter(ephemeralStore);
    }

    @Bean
    public RunResultPublisher runResultPublisher() {
        return new InMemoryRunResultPublisher();
    }

    @Bean
    public ClusterConfigStore clusterConfigStore() {
        return new DynamoDbClusterConfigStore();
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

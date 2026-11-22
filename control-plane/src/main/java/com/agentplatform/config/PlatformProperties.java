package com.agentplatform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Strongly-typed immutable configuration properties for Agent Platform.
 * Follows Java 25 record conventions with default values aligned to application.yml.
 */
@ConfigurationProperties(prefix = "agentplatform")
public record PlatformProperties(
    @DefaultValue Cluster cluster,
    @DefaultValue Ephemeral ephemeral,
    @DefaultValue Messaging messaging,
    @DefaultValue Security security,
    @DefaultValue Storage storage,
    @DefaultValue Worker worker,
    @DefaultValue Orchestration orchestration,
    @DefaultValue Rag rag,
    @DefaultValue Git git,
    @DefaultValue Analytics analytics
) {
    public record Cluster(
        @DefaultValue("control-node-local") String nodeId,
        @DefaultValue("dev") String environment,
        @DefaultValue("dynamodb") String configStore
    ) {}

    public record Ephemeral(
        @DefaultValue("redis") String store,
        @DefaultValue("redis://localhost:6379") String redisUri
    ) {}

    public record Messaging(
        @DefaultValue("localhost:9092") String kafkaBootstrapServers,
        @DefaultValue("agent-run-results-v1") String topic
    ) {}

    public record Security(
        @DefaultValue("dynamodb") String store,
        @DefaultValue("") String dynamodbEndpoint
    ) {}

    public record Storage(
        @DefaultValue("") String s3Endpoint
    ) {}

    public record Worker(
        @DefaultValue("http://localhost:8000") String endpoints
    ) {}

    public record Orchestration(
        @DefaultValue("localhost:7233") String temporalTarget
    ) {}

    public record Rag(
        @DefaultValue("http://localhost:6333") String qdrantUrl,
        @DefaultValue("agent_knowledge_base") String collection
    ) {}

    public record Git(
        @DefaultValue("agents") String agentsPath,
        @DefaultValue("dev") String devBranch,
        @DefaultValue("main") String prodBranch
    ) {}

    public record Analytics(
        @DefaultValue("http://localhost:8123") String clickhouseUrl,
        @DefaultValue("agent_execution_metrics") String table
    ) {}
}

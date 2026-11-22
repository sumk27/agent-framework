package com.agentplatform.messaging;

import java.util.concurrent.CompletableFuture;

/**
 * Interface-Driven Publisher for Agent Execution Results.
 * Enables streaming durable run results and audit events to Kafka,
 * from where consumers (e.g. ClickHouse Kafka Engine) persist data for OLAP analytics.
 */
public interface RunResultPublisher extends AutoCloseable {

    /**
     * Publishes an execution result event asynchronously.
     *
     * @param event the execution event to publish
     * @return a CompletableFuture indicating completion
     */
    CompletableFuture<Void> publishRunResult(ExecutionEventRecord event);

    /**
     * Publishes an immutable agent specification version snapshot onto Kafka.
     *
     * @param snapshot the snapshot record to publish
     * @return a CompletableFuture indicating completion
     */
    CompletableFuture<Void> publishAgentSnapshot(AgentSnapshotRecord snapshot);

    @Override
    default void close() {
        // Default no-op
    }
}

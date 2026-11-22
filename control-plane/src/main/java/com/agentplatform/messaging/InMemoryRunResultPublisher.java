package com.agentplatform.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-Memory Dev & Test implementation of RunResultPublisher.
 * Captures events in memory for instant assertions without external Kafka broker.
 */
public class InMemoryRunResultPublisher implements RunResultPublisher {

    private final List<ExecutionEventRecord> publishedEvents = new CopyOnWriteArrayList<>();
    private final List<AgentSnapshotRecord> publishedSnapshots = new CopyOnWriteArrayList<>();

    @Override
    public CompletableFuture<Void> publishRunResult(ExecutionEventRecord event) {
        publishedEvents.add(event);
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> publishAgentSnapshot(AgentSnapshotRecord snapshot) {
        publishedSnapshots.add(snapshot);
        return CompletableFuture.completedFuture(null);
    }

    public List<ExecutionEventRecord> getPublishedEvents() {
        return List.copyOf(publishedEvents);
    }

    public List<AgentSnapshotRecord> getPublishedSnapshots() {
        return List.copyOf(publishedSnapshots);
    }

    public void clear() {
        publishedEvents.clear();
        publishedSnapshots.clear();
    }
}

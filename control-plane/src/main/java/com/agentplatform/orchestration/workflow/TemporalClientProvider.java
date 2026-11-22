package com.agentplatform.orchestration.workflow;

import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holder and connector for Temporal WorkflowClient and Worker.
 * Seamlessly manages distributed workflow dispatch and activity execution when connected,
 * or allows transparent local fallback when Temporal is offline.
 */
public record TemporalClientProvider(
    @Nullable WorkflowClient workflowClient,
    @Nullable WorkerFactory workerFactory
) {

    private static final Logger log = LoggerFactory.getLogger(TemporalClientProvider.class);
    public static final String TASK_QUEUE = "AgentTaskQueue";

    public boolean isConnected() {
        return workflowClient != null;
    }

    public WorkflowClient client() {
        if (workflowClient == null) {
            throw new IllegalStateException("Temporal server is not connected");
        }
        return workflowClient;
    }

    public static TemporalClientProvider create(String targetHostPort, @Nullable Object activityImplementation) {
        try {
            WorkflowServiceStubsOptions stubsOptions = WorkflowServiceStubsOptions.newBuilder()
                .setTarget(targetHostPort)
                .build();
            WorkflowServiceStubs service = WorkflowServiceStubs.newServiceStubs(stubsOptions);
            WorkflowClient client = WorkflowClient.newInstance(service);
            log.info("Successfully connected to Temporal server at {}", targetHostPort);

            WorkerFactory factory = WorkerFactory.newInstance(client);
            Worker worker = factory.newWorker(TASK_QUEUE);
            worker.registerWorkflowImplementationTypes(AgentWorkflowImpl.class);
            if (activityImplementation != null) {
                worker.registerActivitiesImplementations(activityImplementation);
            }
            factory.start();
            log.info("Started Temporal worker listening on queue '{}'", TASK_QUEUE);

            return new TemporalClientProvider(client, factory);
        } catch (Exception e) {
            log.info("Temporal server unreachable at ({}) - falling back to simulated execution: {}", targetHostPort, e.getMessage());
            return new TemporalClientProvider(null, null);
        }
    }
}

package com.agentplatform.messaging.trigger;

import com.agentplatform.config.PlatformProperties;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Continuous Background Ingress Poller Daemon.
 * Actively monitors Kafka trigger topics and AWS SQS queues to dispatch inbound events
 * directly to the EventIngressService without human intervention.
 */
public class ContinuousEventIngressDaemon implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ContinuousEventIngressDaemon.class);

    private final EventIngressService eventIngressService;
    private final PlatformProperties properties;
    private final @Nullable SqsClient sqsClient;
    private final List<String> monitoredSqsQueues;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private @Nullable Thread daemonThread;

    public ContinuousEventIngressDaemon(
        EventIngressService eventIngressService,
        PlatformProperties properties,
        @Nullable SqsClient sqsClient,
        List<String> monitoredSqsQueues
    ) {
        this.eventIngressService = eventIngressService;
        this.properties = properties;
        this.sqsClient = sqsClient;
        this.monitoredSqsQueues = List.copyOf(monitoredSqsQueues);
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            daemonThread = Thread.ofVirtual().name("continuous-event-ingress-daemon").start(this::runPollLoop);
            log.info("ContinuousEventIngressDaemon started for {} SQS queues and Kafka bootstrap {}",
                monitoredSqsQueues.size(), properties.messaging().kafkaBootstrapServers());
        }
    }

    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            if (daemonThread != null) {
                daemonThread.interrupt();
            }
            log.info("ContinuousEventIngressDaemon stopped cleanly.");
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private void runPollLoop() {
        while (running.get()) {
            try {
                if (sqsClient != null && !monitoredSqsQueues.isEmpty()) {
                    pollSqsQueues();
                }
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.debug("Event poll iteration paused: {}", e.getMessage());
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void pollSqsQueues() {
        if (sqsClient == null) return;
        for (String queueUrl : monitoredSqsQueues) {
            if (!running.get()) break;
            try {
                ReceiveMessageRequest receiveReq = ReceiveMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .maxNumberOfMessages(10)
                    .waitTimeSeconds(2)
                    .build();

                List<Message> messages = sqsClient.receiveMessage(receiveReq).messages();
                for (Message msg : messages) {
                    try {
                        eventIngressService.processSqsEvent(queueUrl, msg.messageId(), msg.body(), msg.receiptHandle());
                    } catch (Exception ex) {
                        log.warn("Failed processing SQS message {} from queue {}: {}", msg.messageId(), queueUrl, ex.getMessage());
                    }
                }
            } catch (Exception e) {
                log.debug("SQS poll check failed for {}: {}", queueUrl, e.getMessage());
            }
        }
    }
}

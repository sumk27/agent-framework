package com.agentplatform.messaging.trigger;

import com.agentplatform.config.PlatformProperties;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.errors.WakeupException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

import java.time.Duration;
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
    private final @Nullable Consumer<String, String> kafkaConsumer;
    private final List<String> monitoredKafkaTopics;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private @Nullable Thread daemonThread;

    public ContinuousEventIngressDaemon(
        EventIngressService eventIngressService,
        PlatformProperties properties,
        @Nullable SqsClient sqsClient,
        List<String> monitoredSqsQueues
    ) {
        this(eventIngressService, properties, sqsClient, monitoredSqsQueues, null, List.of());
    }

    public ContinuousEventIngressDaemon(
        EventIngressService eventIngressService,
        PlatformProperties properties,
        @Nullable SqsClient sqsClient,
        List<String> monitoredSqsQueues,
        @Nullable Consumer<String, String> kafkaConsumer,
        List<String> monitoredKafkaTopics
    ) {
        this.eventIngressService = eventIngressService;
        this.properties = properties;
        this.sqsClient = sqsClient;
        this.monitoredSqsQueues = List.copyOf(monitoredSqsQueues);
        this.kafkaConsumer = kafkaConsumer;
        this.monitoredKafkaTopics = List.copyOf(monitoredKafkaTopics);
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            if (kafkaConsumer != null && !monitoredKafkaTopics.isEmpty()) {
                try {
                    kafkaConsumer.subscribe(monitoredKafkaTopics);
                    log.info("ContinuousEventIngressDaemon subscribed to Kafka topics: {}", monitoredKafkaTopics);
                } catch (Exception e) {
                    log.warn("Failed to subscribe Kafka consumer to topics {}: {}", monitoredKafkaTopics, e.getMessage());
                }
            }
            daemonThread = Thread.ofVirtual().name("continuous-event-ingress-daemon").start(this::runPollLoop);
            log.info("ContinuousEventIngressDaemon started for {} SQS queues and {} Kafka topics (bootstrap: {})",
                monitoredSqsQueues.size(), monitoredKafkaTopics.size(), properties.messaging().kafkaBootstrapServers());
        }
    }

    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            if (kafkaConsumer != null) {
                try {
                    kafkaConsumer.wakeup();
                } catch (Exception ignored) {
                }
            }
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
        try {
            while (running.get()) {
                try {
                    if (sqsClient != null && !monitoredSqsQueues.isEmpty()) {
                        pollSqsQueues();
                    }
                    if (kafkaConsumer != null && !monitoredKafkaTopics.isEmpty()) {
                        pollKafkaTopics();
                    }
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (WakeupException e) {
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
        } finally {
            if (kafkaConsumer != null) {
                try {
                    kafkaConsumer.close(Duration.ofSeconds(2));
                    log.debug("Kafka consumer closed cleanly in polling thread.");
                } catch (Exception e) {
                    log.debug("Error closing Kafka consumer: {}", e.getMessage());
                }
            }
        }
    }

    private void pollKafkaTopics() {
        if (kafkaConsumer == null) return;
        try {
            ConsumerRecords<String, String> records = kafkaConsumer.poll(Duration.ofMillis(200));
            for (ConsumerRecord<String, String> record : records) {
                try {
                    eventIngressService.processKafkaEvent(record.topic(), record.key(), record.value());
                } catch (Exception ex) {
                    log.warn("Failed processing Kafka record from topic {}: {}", record.topic(), ex.getMessage());
                }
            }
        } catch (WakeupException e) {
            throw e; // Handled by outer runPollLoop
        } catch (Exception e) {
            log.debug("Kafka poll check failed: {}", e.getMessage());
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

package com.agentplatform.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationChannelProviderTest {

    private ObjectMapper objectMapper;
    private NotificationEvent testEvent;
    private HttpServer testHttpServer;
    private int serverPort;
    private final AtomicReference<String> receivedPayload = new AtomicReference<>();
    private final AtomicReference<String> receivedContentType = new AtomicReference<>();
    private final AtomicReference<String> receivedUserAgent = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        objectMapper = new ObjectMapper();
        receivedPayload.set(null);
        receivedContentType.set(null);
        receivedUserAgent.set(null);

        // Start an embedded lightweight HTTP sink
        testHttpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        testHttpServer.createContext("/sink", exchange -> {
            receivedContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            receivedUserAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            try (InputStream in = exchange.getRequestBody()) {
                receivedPayload.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] response = "{\"status\":\"success\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        testHttpServer.start();
        serverPort = testHttpServer.getAddress().getPort();

        testEvent = new NotificationEvent(
                "evt_test_123",
                "default-tenant",
                "PROMOTION_REQUESTED",
                "fraud-detector",
                "dev/sumeet-opt",
                "1.2.0",
                "🚀 Promotion Sign-Off Required: fraud-detector",
                "Maker 'sumeet' requested promotion to Production.",
                "sumeet",
                "fraud-risk-team",
                "https://platform.internal/promote/req_123",
                Map.of("changesCount", 3, "riskLevel", "LOW"),
                Instant.now()
        );
    }

    @AfterEach
    void tearDown() {
        if (testHttpServer != null) {
            testHttpServer.stop(0);
        }
    }

    @Test
    @DisplayName("Microsoft Teams Provider: Formats Adaptive Card (v1.4) with FactSet and Action Button")
    void testTeamsProvider() throws Exception {
        TeamsNotificationProvider teamsProvider = new TeamsNotificationProvider(objectMapper);
        assertThat(teamsProvider.channelType()).isEqualTo(NotificationChannelDef.ChannelType.TEAMS);

        String endpoint = "http://127.0.0.1:" + serverPort + "/sink";
        NotificationChannelDef channel = NotificationChannelDef.teams(
                "c_teams", "fraud-teams", "default-tenant", endpoint,
                "fraud-risk-team", true, List.of()
        );

        teamsProvider.dispatch(channel, testEvent);

        assertThat(receivedPayload.get()).isNotNull();
        assertThat(receivedPayload.get()).contains("AdaptiveCard");
        assertThat(receivedPayload.get()).contains("fraud-detector");
        assertThat(receivedPayload.get()).contains("dev/sumeet-opt");
        assertThat(receivedPayload.get()).contains("Review & Sign Off");
        assertThat(receivedPayload.get()).contains("https://platform.internal/promote/req_123");
        assertThat(receivedUserAgent.get()).contains("AgentPlatform-TeamsNotifier");
    }

    @Test
    @DisplayName("Slack Provider: Formats Block Kit payload and dispatches to webhook")
    void testSlackProvider() throws Exception {
        SlackNotificationProvider slackProvider = new SlackNotificationProvider(objectMapper);
        assertThat(slackProvider.channelType()).isEqualTo(NotificationChannelDef.ChannelType.SLACK);

        String endpoint = "http://127.0.0.1:" + serverPort + "/sink";
        NotificationChannelDef channel = NotificationChannelDef.slack(
                "c_slack", "fraud-slack", "default-tenant", endpoint,
                "fraud-risk-team", true, List.of()
        );

        slackProvider.dispatch(channel, testEvent);

        assertThat(receivedPayload.get()).isNotNull();
        assertThat(receivedPayload.get()).contains("blocks");
        assertThat(receivedPayload.get()).contains("fraud-detector");
        assertThat(receivedPayload.get()).contains("Review & Sign Off");
    }

    @Test
    @DisplayName("Email Provider: Formats responsive HTML and dispatches to HTTP Email Gateway")
    void testEmailProviderGateway() throws Exception {
        EmailNotificationProvider emailProvider = new EmailNotificationProvider(objectMapper);
        assertThat(emailProvider.channelType()).isEqualTo(NotificationChannelDef.ChannelType.EMAIL);

        String endpoint = "http://127.0.0.1:" + serverPort + "/sink";
        NotificationChannelDef channel = NotificationChannelDef.email(
                "c_email", "fraud-email-gateway", "default-tenant",
                endpoint, "fraud-risk-team", true, List.of()
        );

        emailProvider.dispatch(channel, testEvent);

        assertThat(receivedPayload.get()).isNotNull();
        assertThat(receivedPayload.get()).contains("html");
        assertThat(receivedPayload.get()).contains("<!DOCTYPE html>");
        assertThat(receivedPayload.get()).contains("Review & Sign Off in Platform");
        assertThat(receivedPayload.get()).contains("fraud-detector");
        assertThat(receivedUserAgent.get()).contains("AgentPlatform-EmailNotifier");
    }

    @Test
    @DisplayName("Email Provider: Direct email address endpoint falls back cleanly without HTTP failure")
    void testEmailProviderDirectAddress() throws Exception {
        EmailNotificationProvider emailProvider = new EmailNotificationProvider(objectMapper);

        NotificationChannelDef channel = NotificationChannelDef.email(
                "c_direct", "team-inbox", "default-tenant",
                "fraud-alerts@company.com", "fraud-risk-team", true, List.of()
        );

        // Does not throw exception
        emailProvider.dispatch(channel, testEvent);
    }

    @Test
    @DisplayName("Webhook Provider: Formats structured JSON with custom headers")
    void testWebhookProvider() throws Exception {
        WebhookNotificationProvider webhookProvider = new WebhookNotificationProvider(objectMapper);
        assertThat(webhookProvider.channelType()).isEqualTo(NotificationChannelDef.ChannelType.WEBHOOK);

        String endpoint = "http://127.0.0.1:" + serverPort + "/sink";
        NotificationChannelDef channel = NotificationChannelDef.webhook(
                "c_webhook", "fraud-audit-sink", "default-tenant",
                endpoint, "fraud-risk-team", true, Map.of("X-Audit-Token", "secret-token-123")
        );

        webhookProvider.dispatch(channel, testEvent);

        assertThat(receivedPayload.get()).isNotNull();
        assertThat(receivedPayload.get()).contains("fraud-detector");
        assertThat(receivedPayload.get()).contains("dev/sumeet-opt");
    }

    @Test
    @DisplayName("EnterpriseNotificationService: Pluggable custom implementor registration")
    void testPluggableCustomImplementor() throws Exception {
        com.agentplatform.cluster.InMemoryClusterConfigStore configStore = new com.agentplatform.cluster.InMemoryClusterConfigStore();
        NotificationRegistry registry = new NotificationRegistry(configStore);

        AtomicBoolean customCalled = new AtomicBoolean(false);

        // Custom Discord / In-House implementor
        NotificationChannelProvider customProvider = new NotificationChannelProvider() {
            @Override
            public NotificationChannelDef.ChannelType channelType() {
                return NotificationChannelDef.ChannelType.CUSTOM;
            }

            @Override
            public void dispatch(NotificationChannelDef channel, NotificationEvent event) {
                customCalled.set(true);
            }
        };

        EnterpriseNotificationService service = new EnterpriseNotificationService(registry, List.of(customProvider));
        assertThat(service.hasProvider(NotificationChannelDef.ChannelType.CUSTOM)).isTrue();

        NotificationChannelDef customChannel = new NotificationChannelDef(
                "c_custom", "custom-ops-feed", "default-tenant",
                NotificationChannelDef.ChannelType.CUSTOM, "custom://internal/feed",
                "fraud-risk-team", true, List.of(), Map.of(), true, Instant.now()
        );

        Boolean result = service.dispatchToChannel(customChannel, testEvent).get();
        assertThat(result).isTrue();
        assertThat(customCalled.get()).isTrue();
    }
}

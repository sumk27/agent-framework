package com.agentplatform.api;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.notification.EnterpriseNotificationService;
import com.agentplatform.notification.NotificationChannelDef;
import com.agentplatform.notification.NotificationRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationApiControllerTest {

    private InMemoryClusterConfigStore configStore;
    private NotificationRegistry registry;
    private EnterpriseNotificationService notificationService;
    private NotificationApiController controller;

    @BeforeEach
    void setUp() {
        configStore = new InMemoryClusterConfigStore();
        registry = new NotificationRegistry(configStore);
        notificationService = new EnterpriseNotificationService(registry, new ObjectMapper());
        controller = new NotificationApiController(registry, notificationService);
    }

    @Test
    @DisplayName("Channel Registration and Retrieval Lifecycle")
    void testChannelLifecycle() {
        // 1. Register Slack channel
        var req = new NotificationApiController.ChannelRegistrationRequest(
                "sre-slack",
                NotificationChannelDef.ChannelType.SLACK,
                "https://hooks.slack.com/services/test-sre",
                "sre-team",
                true,
                List.of("PROMOTION_REQUESTED"),
                Map.of(),
                true
        );

        ResponseEntity<NotificationChannelDef> regResp = controller.registerChannel("default-tenant", req);
        assertThat(regResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(regResp.getBody()).isNotNull();
        assertThat(regResp.getBody().name()).isEqualTo("sre-slack");
        assertThat(regResp.getBody().isDefault()).isTrue();

        // 2. List channels
        ResponseEntity<List<NotificationChannelDef>> listResp = controller.listChannels("default-tenant");
        assertThat(listResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listResp.getBody()).hasSize(1);
        assertThat(listResp.getBody().get(0).name()).isEqualTo("sre-slack");

        // 3. Get channel by name
        ResponseEntity<?> getResp = controller.getChannel("sre-slack", "default-tenant");
        assertThat(getResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4. Test channel dispatch
        ResponseEntity<?> testResp = controller.testChannel("sre-slack", "default-tenant");
        assertThat(testResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5. Register Teams and Email channels
        var teamsReq = new NotificationApiController.ChannelRegistrationRequest(
                "sre-teams",
                NotificationChannelDef.ChannelType.TEAMS,
                "https://outlook.office.com/webhook/test-teams",
                "sre-team",
                false,
                List.of("PROMOTION_APPROVED"),
                Map.of(),
                true
        );
        var emailReq = new NotificationApiController.ChannelRegistrationRequest(
                "sre-email",
                NotificationChannelDef.ChannelType.EMAIL,
                "sre-team@company.internal",
                "sre-team",
                false,
                List.of(),
                Map.of(),
                true
        );
        controller.registerChannel("default-tenant", teamsReq);
        controller.registerChannel("default-tenant", emailReq);

        ResponseEntity<List<NotificationChannelDef>> multiList = controller.listChannels("default-tenant");
        assertThat(multiList.getBody()).hasSize(3);

        // 6. Delete channel
        ResponseEntity<?> delResp = controller.deleteChannel("sre-slack", "default-tenant");
        assertThat(delResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<?> getAfterDel = controller.getChannel("sre-slack", "default-tenant");
        assertThat(getAfterDel.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
